/*
 * Copyright (c) 2026 Aryamind SARL. All rights reserved.
 *
 * This file is part of Onde commercial software.
 * Use is governed by the proprietary license at the repository root
 * (see LICENSE file). Commercial license terms apply.
 *
 * Unauthorized copying, distribution, modification, or use of this
 * file, via any medium, is strictly prohibited.
 */
package io.onde.witness.core.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.onde.witness.core.EventSource;
import io.onde.witness.core.OffsetCommittable;
import io.onde.witness.core.RawEvent;
import io.onde.witness.core.resilience.ResilienceConfig.RetryPolicy;
import java.net.SocketException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link ResilientEventSource} (D54, prompt 09.05 §3 + §7). */
class ResilientEventSourceTest {

    private static final RetryPolicy FAST_POLICY =
            new RetryPolicy(
                    5, Duration.ofMillis(1), Duration.ofMillis(5), Duration.ofSeconds(1), 2.0d);

    @Test
    void retriesTransientPollFailuresAndSucceeds() {
        AtomicInteger startCalls = new AtomicInteger(0);
        CountingMetrics metrics = new CountingMetrics();
        ResilientEventSource source =
                new ResilientEventSource(
                        () ->
                                new EventSource() {
                                    @Override
                                    public void start(Consumer<RawEvent> callback) {
                                        int n = startCalls.incrementAndGet();
                                        if (n < 3) {
                                            throw new RuntimeException(
                                                    "broker blip", new SocketException("reset"));
                                        }
                                        // Third instance returns cleanly (end of stream).
                                    }

                                    @Override
                                    public void close() {}
                                },
                        FAST_POLICY,
                        metrics);

        source.start(evt -> {});
        assertThat(startCalls.get()).isEqualTo(3);
        assertThat(metrics.count("onde_witness_kafka_poll_retries_total")).isEqualTo(2);
        assertThat(metrics.count("onde_witness_kafka_poll_failures_total")).isZero();
    }

    @Test
    void doesNotRetryFatalErrors() {
        AtomicInteger startCalls = new AtomicInteger(0);
        CountingMetrics metrics = new CountingMetrics();
        ResilientEventSource source =
                new ResilientEventSource(
                        () ->
                                new EventSource() {
                                    @Override
                                    public void start(Consumer<RawEvent> callback) {
                                        startCalls.incrementAndGet();
                                        throw new IllegalArgumentException(
                                                "missing topic configuration");
                                    }

                                    @Override
                                    public void close() {}
                                },
                        FAST_POLICY,
                        metrics);
        assertThatThrownBy(() -> source.start(evt -> {}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(startCalls.get()).isEqualTo(1);
        assertThat(metrics.count("onde_witness_kafka_poll_retries_total")).isZero();
        assertThat(metrics.count("onde_witness_kafka_poll_failures_total")).isEqualTo(1);
    }

    @Test
    void exhaustsRetryBudgetAndIncrementsFailure() {
        AtomicInteger starts = new AtomicInteger(0);
        CountingMetrics metrics = new CountingMetrics();
        RetryPolicy policy =
                new RetryPolicy(
                        3, Duration.ofMillis(1), Duration.ofMillis(2), Duration.ofSeconds(1), 2.0d);
        ResilientEventSource source =
                new ResilientEventSource(
                        () ->
                                new EventSource() {
                                    @Override
                                    public void start(Consumer<RawEvent> callback) {
                                        starts.incrementAndGet();
                                        throw new RuntimeException(
                                                "perma-broken", new SocketException("reset"));
                                    }

                                    @Override
                                    public void close() {}
                                },
                        policy,
                        metrics);
        assertThatThrownBy(() -> source.start(evt -> {})).isInstanceOf(RuntimeException.class);
        assertThat(starts.get()).isEqualTo(3);
        assertThat(metrics.count("onde_witness_kafka_poll_retries_total")).isEqualTo(2);
        assertThat(metrics.count("onde_witness_kafka_poll_failures_total")).isEqualTo(1);
    }

    @Test
    void offsetCommittableForwardsToActiveSource() {
        AtomicReference<Long> committedHlc = new AtomicReference<>();
        ResilientEventSource source =
                new ResilientEventSource(
                        () -> new CommittableSource(() -> {}, committedHlc),
                        FAST_POLICY,
                        WitnessMetrics.noop());
        // Drive a start so `active` is set.
        source.start(evt -> {});
        source.commitDurable(42L);
        assertThat(committedHlc.get()).isEqualTo(42L);
    }

    @Test
    void closeStopsRetryLoop() throws Exception {
        AtomicInteger startCalls = new AtomicInteger();
        AtomicReference<Thread> pollThread = new AtomicReference<>();
        ResilientEventSource source =
                new ResilientEventSource(
                        () ->
                                new EventSource() {
                                    @Override
                                    public void start(Consumer<RawEvent> callback) {
                                        startCalls.incrementAndGet();
                                        pollThread.set(Thread.currentThread());
                                        // Long-running poll: blocks until close interrupts.
                                        try {
                                            Thread.sleep(60_000);
                                        } catch (InterruptedException ie) {
                                            Thread.currentThread().interrupt();
                                        }
                                    }

                                    @Override
                                    public void close() {
                                        // Interrupt the poll thread that called start(), not
                                        // whichever thread invoked close() — emulating a real
                                        // adapter close path.
                                        Thread t = pollThread.get();
                                        if (t != null) {
                                            t.interrupt();
                                        }
                                    }
                                },
                        FAST_POLICY,
                        WitnessMetrics.noop());
        Thread runner = new Thread(() -> source.start(evt -> {}));
        runner.setDaemon(true);
        runner.start();
        Thread.sleep(50);
        source.close();
        runner.join(2_000);
        assertThat(runner.isAlive()).isFalse();
        assertThat(startCalls.get()).isEqualTo(1);
    }

    /** Source that records the most-recent {@code commitDurable} HLC into a shared ref. */
    private static final class CommittableSource implements EventSource, OffsetCommittable {
        private final Runnable onStart;
        private final AtomicReference<Long> sink;

        CommittableSource(Runnable onStart, AtomicReference<Long> sink) {
            this.onStart = onStart;
            this.sink = sink;
        }

        @Override
        public void start(Consumer<RawEvent> callback) {
            onStart.run();
        }

        @Override
        public void commitDurable(long upToHlc) {
            sink.set(upToHlc);
        }

        @Override
        public void close() {}
    }

    /** Trivial in-memory counter for assertions. */
    private static final class CountingMetrics implements WitnessMetrics {
        private final ConcurrentMap<String, AtomicInteger> counters = new ConcurrentHashMap<>();

        @Override
        public void increment(String counterName) {
            counters.computeIfAbsent(counterName, k -> new AtomicInteger()).incrementAndGet();
        }

        int count(String name) {
            AtomicInteger c = counters.get(name);
            return c == null ? 0 : c.get();
        }
    }
}
