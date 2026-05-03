/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/**
 * Source of raw events for Onde Witness. Implementations adapt external INPUT systems (Kafka,
 * Postgres CDC, webhooks, etc.) to a stream of {@link RawEvent} instances that the proof pipeline
 * can sign and chain.
 *
 * <p>This interface is for INPUT sources only. OUTPUT destinations for produced {@code .owp} files
 * (filesystem, S3, blob storage) use the parallel {@link ProofWriter} SPI.
 *
 * <p>Concrete {@link EventSource} implementations live in the {@code onde-adapters} repository.
 * Each implementation registers via Java's {@link java.util.ServiceLoader} mechanism with a {@link
 * EventSourceFactory} entry under {@code
 * META-INF/services/io.onde.witness.core.EventSourceFactory}.
 *
 * <p>Per the Option B distribution model ({@code SPEC_DECISIONS.md} D25 / D31), the Witness Docker
 * image is built with exactly one adapter flavor; the active flavor is determined at build time by
 * the Maven profile, not at runtime. {@link io.onde.witness.server.WitnessServerApplication} fails
 * fast if zero or more than one factory is found in the classpath.
 *
 * <p>Real method set lands in week-6 sub-prompt 06.01.
 */
public interface EventSource extends AutoCloseable {

    @Override
    void close();
}
