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

import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.resilience.ResilienceConfig.RetryPolicy;
import java.io.IOException;
import java.net.SocketException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link ResilientProofWriter} (D54, prompt 09.05 §4 + §7). */
class ResilientProofWriterTest {

    @Test
    void retriesTransientFailuresAndSucceeds() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        ProofWriter delegate =
                new ProofWriter() {
                    @Override
                    public void write(String key, byte[] owpBytes) throws IOException {
                        int n = calls.incrementAndGet();
                        if (n < 3) {
                            throw new IOException("transient", new SocketException("reset"));
                        }
                        // Succeed on the third try.
                    }

                    @Override
                    public void close() {}
                };
        CountingMetrics metrics = new CountingMetrics();
        try (ResilientProofWriter writer =
                new ResilientProofWriter(delegate, fastPolicy(5), metrics)) {
            writer.write("k", new byte[] {1, 2, 3});
        }

        assertThat(calls.get()).isEqualTo(3);
        assertThat(metrics.count("onde_witness_s3_write_retries_total")).isEqualTo(2);
        assertThat(metrics.count("onde_witness_s3_write_failures_total")).isZero();
    }

    @Test
    void doesNotRetryFatalErrors() throws IOException {
        AtomicInteger calls = new AtomicInteger(0);
        ProofWriter delegate =
                new ProofWriter() {
                    @Override
                    public void write(String key, byte[] owpBytes) {
                        calls.incrementAndGet();
                        throw new IllegalArgumentException("bad key");
                    }

                    @Override
                    public void close() {}
                };
        CountingMetrics metrics = new CountingMetrics();
        try (ResilientProofWriter writer =
                new ResilientProofWriter(delegate, fastPolicy(5), metrics)) {
            assertThatThrownBy(() -> writer.write("k", new byte[] {1}))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(calls.get()).as("fatal errors short-circuit retry").isEqualTo(1);
        assertThat(metrics.count("onde_witness_s3_write_failures_total")).isEqualTo(1);
        assertThat(metrics.count("onde_witness_s3_write_retries_total")).isZero();
    }

    @Test
    void exhaustsRetriesThenIncrementsFailureCounter() throws IOException {
        AtomicInteger calls = new AtomicInteger(0);
        ProofWriter delegate =
                new ProofWriter() {
                    @Override
                    public void write(String key, byte[] owpBytes) throws IOException {
                        calls.incrementAndGet();
                        throw new IOException("perma-broken", new SocketException("reset"));
                    }

                    @Override
                    public void close() {}
                };
        CountingMetrics metrics = new CountingMetrics();
        try (ResilientProofWriter writer =
                new ResilientProofWriter(delegate, fastPolicy(3), metrics)) {
            assertThatThrownBy(() -> writer.write("k", new byte[] {1}))
                    .isInstanceOf(IOException.class);
        }
        assertThat(calls.get()).isEqualTo(3);
        assertThat(metrics.count("onde_witness_s3_write_retries_total")).isEqualTo(2);
        assertThat(metrics.count("onde_witness_s3_write_failures_total")).isEqualTo(1);
    }

    @Test
    void perAttemptTimeoutFiresAndIsRetryable() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        AtomicReference<Throwable> firstAttempt = new AtomicReference<>();
        ProofWriter delegate =
                new ProofWriter() {
                    @Override
                    public void write(String key, byte[] owpBytes) throws IOException {
                        int n = calls.incrementAndGet();
                        if (n == 1) {
                            // First attempt sleeps past the per-attempt timeout.
                            try {
                                Thread.sleep(500);
                            } catch (InterruptedException ie) {
                                firstAttempt.set(ie);
                                Thread.currentThread().interrupt();
                                throw new IOException("interrupted", ie);
                            }
                        }
                        // Subsequent attempts are fast.
                    }

                    @Override
                    public void close() {}
                };
        CountingMetrics metrics = new CountingMetrics();
        RetryPolicy policy =
                new RetryPolicy(
                        3,
                        Duration.ofMillis(10),
                        Duration.ofMillis(50),
                        Duration.ofMillis(50), // attempt timeout 50ms < first-attempt 500ms sleep
                        2.0d);
        try (ResilientProofWriter writer = new ResilientProofWriter(delegate, policy, metrics)) {
            writer.write("k", new byte[] {1});
        }
        assertThat(calls.get()).isGreaterThanOrEqualTo(2);
        assertThat(metrics.count("onde_witness_s3_write_timeouts_total")).isEqualTo(1);
        assertThat(metrics.count("onde_witness_s3_write_retries_total")).isGreaterThanOrEqualTo(1);
    }

    @Test
    void closeDelegates() throws Exception {
        AtomicInteger closeCalls = new AtomicInteger(0);
        ProofWriter delegate =
                new ProofWriter() {
                    @Override
                    public void write(String key, byte[] owpBytes) {}

                    @Override
                    public void close() {
                        closeCalls.incrementAndGet();
                    }
                };
        ResilientProofWriter writer =
                new ResilientProofWriter(delegate, fastPolicy(2), WitnessMetrics.noop());
        writer.close();
        assertThat(closeCalls.get()).isEqualTo(1);
    }

    private static RetryPolicy fastPolicy(int maxAttempts) {
        return new RetryPolicy(
                maxAttempts,
                Duration.ofMillis(1),
                Duration.ofMillis(5),
                Duration.ofSeconds(2),
                2.0d);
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

        @SuppressWarnings("unused")
        List<String> seenCounters() {
            return List.copyOf(counters.keySet());
        }
    }
}
