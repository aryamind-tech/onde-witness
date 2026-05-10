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
package io.onde.witness.core.anchor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.onde.witness.core.anchor.TimeAnchoringConfig.TsaEndpoint;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link TimeAnchorScheduler}. The scheduler is exercised by calling {@code tick()}
 * directly (per the prompt 09.14 pragmatic guidance: "don't actually start scheduled tasks in
 * tests; test the unit by invoking the tick method directly"). End-to-end anchor generation is
 * tested through a stub {@link TsaClient} that returns a recorded mock token; no network is hit.
 */
class TimeAnchorSchedulerTest {

    @Test
    void disabledConfigSkipsTick() {
        StubEmitter emitter = new StubEmitter();
        StubTsaClient tsa = new StubTsaClient();
        TimeAnchorScheduler scheduler =
                new TimeAnchorScheduler(
                        TimeAnchoringConfig.disabled(),
                        new FixedHead(new byte[32], 100L),
                        tsa,
                        emitter);
        scheduler.tick();
        assertThat(emitter.events).isEmpty();
        assertThat(scheduler.ticksFired()).isEqualTo(1);
        assertThat(scheduler.anchorsEmitted()).isZero();
    }

    @Test
    void noChainHeadSkipsTick() {
        StubEmitter emitter = new StubEmitter();
        StubTsaClient tsa = new StubTsaClient();
        TimeAnchoringConfig cfg =
                new TimeAnchoringConfig(
                        true, List.of(new TsaEndpoint("http://x", "X")), Duration.ofHours(1), 1);
        TimeAnchorScheduler scheduler =
                new TimeAnchorScheduler(cfg, new FixedHead(null, 0L), tsa, emitter);
        scheduler.tick();
        assertThat(emitter.events).isEmpty();
        assertThat(scheduler.ticksFired()).isEqualTo(1);
    }

    @Test
    void singleTsaTickEmitsOneAnchor() {
        byte[] head = repeated((byte) 0xAB);
        byte[] mockToken = new byte[] {0x30, 0x05, 0x01, 0x02, 0x03, 0x04, 0x05};
        StubEmitter emitter = new StubEmitter();
        StubTsaClient tsa = new StubTsaClient(mockToken);
        TimeAnchoringConfig cfg =
                new TimeAnchoringConfig(
                        true,
                        List.of(new TsaEndpoint("http://x", "X-TSA")),
                        Duration.ofHours(1),
                        1);
        TimeAnchorScheduler scheduler =
                new TimeAnchorScheduler(cfg, new FixedHead(head, 999L), tsa, emitter);
        scheduler.tick();
        assertThat(emitter.events).hasSize(1);
        assertThat(emitter.events.get(0).chainHead()).containsExactly(head);
        assertThat(emitter.events.get(0).token()).containsExactly(mockToken);
        assertThat(emitter.events.get(0).tsaIdentity()).isEqualTo("X-TSA");
        assertThat(emitter.events.get(0).hlc()).isEqualTo(999L);
        assertThat(scheduler.anchorsEmitted()).isEqualTo(1);
        assertThat(tsa.lastDigest).hasSize(32); // SHA-256 of head
    }

    @Test
    void redundancyTwoEmitsTwoAnchors() {
        StubEmitter emitter = new StubEmitter();
        StubTsaClient tsa = new StubTsaClient(new byte[] {0x30, 0x01, 0x00});
        TimeAnchoringConfig cfg =
                new TimeAnchoringConfig(
                        true,
                        List.of(
                                new TsaEndpoint("http://a", "A-TSA"),
                                new TsaEndpoint("http://b", "B-TSA"),
                                new TsaEndpoint("http://c", "C-TSA")),
                        Duration.ofHours(1),
                        2);
        TimeAnchorScheduler scheduler =
                new TimeAnchorScheduler(
                        cfg, new FixedHead(repeated((byte) 0x11), 1L), tsa, emitter);
        scheduler.tick();
        assertThat(emitter.events).hasSize(2);
        assertThat(emitter.events.get(0).tsaIdentity()).isEqualTo("A-TSA");
        assertThat(emitter.events.get(1).tsaIdentity()).isEqualTo("B-TSA");
    }

    @Test
    void tsaFailureIsLoggedAndSkipped() {
        // First TSA throws; second succeeds. With redundancy=1 we still get exactly one anchor.
        StubEmitter emitter = new StubEmitter();
        FailingThenOkTsaClient tsa = new FailingThenOkTsaClient();
        TimeAnchoringConfig cfg =
                new TimeAnchoringConfig(
                        true,
                        List.of(
                                new TsaEndpoint("http://broken", "Broken"),
                                new TsaEndpoint("http://ok", "OK")),
                        Duration.ofHours(1),
                        1);
        TimeAnchorScheduler scheduler =
                new TimeAnchorScheduler(
                        cfg, new FixedHead(repeated((byte) 0x22), 1L), tsa, emitter);
        scheduler.tick();
        assertThat(emitter.events).hasSize(1);
        assertThat(emitter.events.get(0).tsaIdentity()).isEqualTo("OK");
    }

    @Test
    void allTsasFailEmitsNothingButContinues() {
        StubEmitter emitter = new StubEmitter();
        AlwaysFailTsaClient tsa = new AlwaysFailTsaClient();
        TimeAnchoringConfig cfg =
                new TimeAnchoringConfig(
                        true,
                        List.of(new TsaEndpoint("http://broken", "Broken")),
                        Duration.ofHours(1),
                        1);
        TimeAnchorScheduler scheduler =
                new TimeAnchorScheduler(
                        cfg, new FixedHead(repeated((byte) 0x33), 1L), tsa, emitter);
        // First tick — all TSAs fail; scheduler should not throw.
        scheduler.tick();
        // Second tick — same; still no throw, no emissions.
        scheduler.tick();
        assertThat(emitter.events).isEmpty();
        assertThat(scheduler.ticksFired()).isEqualTo(2);
        assertThat(scheduler.anchorsEmitted()).isZero();
    }

    @Test
    void configRejectsEnabledWithEmptyTsaList() {
        assertThatThrownBy(() -> new TimeAnchoringConfig(true, List.of(), Duration.ofHours(1), 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tsa_endpoints");
    }

    @Test
    void configCapsRedundancyToAvailableEndpoints() {
        // With 1 endpoint and redundancy=5, the constructor caps redundancy to 1.
        TimeAnchoringConfig cfg =
                new TimeAnchoringConfig(
                        true, List.of(new TsaEndpoint("http://a", "A")), Duration.ofHours(1), 5);
        assertThat(cfg.redundancy()).isEqualTo(1);
    }

    @Test
    void configRejectsZeroOrNegativeCadence() {
        assertThatThrownBy(
                        () ->
                                new TimeAnchoringConfig(
                                        true,
                                        List.of(new TsaEndpoint("http://a", "A")),
                                        Duration.ZERO,
                                        1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cadence");
        assertThatThrownBy(
                        () ->
                                new TimeAnchoringConfig(
                                        true,
                                        List.of(new TsaEndpoint("http://a", "A")),
                                        Duration.ofSeconds(-1),
                                        1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cadence");
    }

    private static byte[] repeated(byte b) {
        byte[] out = new byte[32];
        java.util.Arrays.fill(out, b);
        return out;
    }

    // ---------- stubs ----------

    private record EmittedAnchor(byte[] chainHead, byte[] token, String tsaIdentity, long hlc) {}

    private static final class StubEmitter implements AnchorEmitter {
        final List<EmittedAnchor> events = new ArrayList<>();

        @Override
        public void emitAnchor(byte[] chainHead, byte[] token, String tsaIdentity, long hlc) {
            events.add(new EmittedAnchor(chainHead.clone(), token.clone(), tsaIdentity, hlc));
        }
    }

    private record FixedHead(byte[] head, long hlc) implements ChainHeadProvider {
        @Override
        public byte[] currentHeadHash() {
            return head;
        }

        @Override
        public long currentHlc() {
            return hlc;
        }
    }

    private static final class StubTsaClient implements TsaClient {
        private final byte[] token;
        byte[] lastDigest;

        StubTsaClient() {
            this(new byte[] {0x30, 0x00});
        }

        StubTsaClient(byte[] token) {
            this.token = token;
        }

        @Override
        public byte[] requestToken(TsaEndpoint endpoint, byte[] sha256ChainHead) {
            this.lastDigest = sha256ChainHead.clone();
            return token.clone();
        }
    }

    private static final class FailingThenOkTsaClient implements TsaClient {
        private int callCount = 0;

        @Override
        public byte[] requestToken(TsaEndpoint endpoint, byte[] sha256ChainHead)
                throws TsaClientException {
            callCount++;
            if (callCount == 1) throw new TsaClientException("simulated TSA outage");
            return new byte[] {0x30, 0x01, 0x00};
        }
    }

    private static final class AlwaysFailTsaClient implements TsaClient {
        @Override
        public byte[] requestToken(TsaEndpoint endpoint, byte[] sha256ChainHead)
                throws TsaClientException {
            throw new TsaClientException("always-fail TSA stub");
        }
    }
}
