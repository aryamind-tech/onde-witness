/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/**
 * Drains an {@link EventSource}, builds {@code .owp} proofs over batches of events (using the
 * canonical hash + signature primitives from {@code onde-protocol} and the {@code .owp} writer from
 * {@code onde-verify}), and hands each completed proof to the configured {@link ProofWriter}.
 *
 * <p>Real implementation lands in week-6 sub-prompt 06.02. The pipeline is responsible for:
 *
 * <ul>
 *   <li>Atomic file writes (delegated to {@link ProofWriter#write}).
 *   <li>File-to-file chaining (each {@code .owp} references the previous file's terminal hash).
 *   <li>Witness-side signing of each {@code .owp}.
 *   <li>Tracking source position (Kafka offset, CDC LSN, etc.) so it does not re-ingest on restart.
 *   <li>File rotation policy (hourly, daily, by event count, by size).
 * </ul>
 */
public final class ProofPipeline implements AutoCloseable {

    private ProofPipeline() {}

    @Override
    public void close() {
        // Real implementation lands in week-6 sub-prompt 06.02.
    }
}
