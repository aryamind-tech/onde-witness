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

import io.onde.witness.core.anchor.TimeAnchoringConfig.TsaEndpoint;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Periodic anchor scheduler per D50.3 (prompt 09.14). Wires together a {@link ChainHeadProvider}
 * (sample current chain head + HLC), a {@link TsaClient} (request RFC 3161 token from each
 * configured TSA), and an {@link AnchorEmitter} (append the resulting {@code ExternalTimeAnchor}
 * lifecycle event to the producer's chain).
 *
 * <p>{@link #start()} schedules a periodic tick at {@code config.cadence()}. {@link #tick()} runs
 * one anchor cycle synchronously — tests call {@code tick()} directly to exercise the
 * generate-token-and-emit path without spinning up the executor.
 *
 * <p>Per D50.3, TSA failures are logged-and-skipped: a TSA outage must not block chain writes. If
 * ALL configured TSAs fail in a tick, the cycle records a warning and the next tick retries.
 */
public final class TimeAnchorScheduler implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(TimeAnchorScheduler.class);

    private final TimeAnchoringConfig config;
    private final ChainHeadProvider chainHeadProvider;
    private final TsaClient tsaClient;
    private final AnchorEmitter emitter;
    private final AtomicInteger ticksFired = new AtomicInteger();
    private final AtomicInteger anchorsEmitted = new AtomicInteger();

    private ScheduledExecutorService executor;

    public TimeAnchorScheduler(
            TimeAnchoringConfig config,
            ChainHeadProvider chainHeadProvider,
            TsaClient tsaClient,
            AnchorEmitter emitter) {
        this.config = Objects.requireNonNull(config, "config");
        this.chainHeadProvider = Objects.requireNonNull(chainHeadProvider, "chainHeadProvider");
        this.tsaClient = Objects.requireNonNull(tsaClient, "tsaClient");
        this.emitter = Objects.requireNonNull(emitter, "emitter");
    }

    /**
     * Begin scheduled execution. No-op if {@code config.enabled() == false}. The first tick fires
     * after one cadence interval; this matches the D50.3 description ("on each cadence tick…")
     * without requiring an immediate-on-start anchor.
     */
    public synchronized void start() {
        if (!config.enabled()) {
            LOG.info("time anchoring disabled — scheduler not started");
            return;
        }
        if (executor != null) {
            return; // already started
        }
        executor =
                Executors.newSingleThreadScheduledExecutor(
                        r -> {
                            Thread t = new Thread(r, "onde-witness-time-anchor");
                            t.setDaemon(true);
                            return t;
                        });
        long cadenceMs = config.cadence().toMillis();
        executor.scheduleAtFixedRate(this::tickSafe, cadenceMs, cadenceMs, TimeUnit.MILLISECONDS);
        LOG.info(
                "time anchor scheduler started: cadence={}, redundancy={}, tsa_endpoints={}",
                config.cadence(),
                config.redundancy(),
                config.tsaEndpoints().size());
    }

    @Override
    public synchronized void close() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    /** Run one anchor cycle. Tests call this directly. */
    public void tick() {
        ticksFired.incrementAndGet();
        if (!config.enabled()) {
            return;
        }
        byte[] head = chainHeadProvider.currentHeadHash();
        if (head == null) {
            LOG.debug("no chain head yet — skipping anchor tick");
            return;
        }
        byte[] digest = sha256(head);
        long hlc = chainHeadProvider.currentHlc();
        int wanted = Math.min(config.redundancy(), config.tsaEndpoints().size());
        int succeeded = 0;
        int attempted = 0;
        for (int i = 0; i < config.tsaEndpoints().size() && succeeded < wanted; i++) {
            TsaEndpoint endpoint = config.tsaEndpoints().get(i);
            attempted++;
            try {
                byte[] token = tsaClient.requestToken(endpoint, digest);
                emitter.emitAnchor(head, token, endpoint.identity(), hlc);
                anchorsEmitted.incrementAndGet();
                succeeded++;
            } catch (TsaClient.TsaClientException e) {
                LOG.warn(
                        "TSA {} failed during anchor tick ({}); continuing to next endpoint",
                        endpoint.identity(),
                        e.getMessage());
            } catch (RuntimeException e) {
                LOG.warn(
                        "TSA {} threw {} during anchor tick; continuing",
                        endpoint.identity(),
                        e.getClass().getSimpleName());
            }
        }
        if (succeeded == 0 && attempted > 0) {
            LOG.warn(
                    "all {} configured TSA(s) failed this tick; chain integrity unaffected; will"
                            + " retry next tick",
                    attempted);
        }
    }

    /** Number of {@link #tick()} invocations (including those skipped due to no chain head). */
    public int ticksFired() {
        return ticksFired.get();
    }

    /** Number of {@code ExternalTimeAnchor} events successfully emitted. */
    public int anchorsEmitted() {
        return anchorsEmitted.get();
    }

    private void tickSafe() {
        try {
            tick();
        } catch (Throwable t) {
            // The scheduler thread MUST NOT die on a single bad tick — D50.3 demands resilience.
            LOG.error("unexpected error during anchor tick", t);
        }
    }

    private static byte[] sha256(byte[] in) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest(in);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
