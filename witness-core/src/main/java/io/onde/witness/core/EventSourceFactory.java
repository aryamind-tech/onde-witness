/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/**
 * SPI for adapter discovery. Each adapter module in {@code onde-adapters} registers a factory via
 * {@code META-INF/services/io.onde.witness.core.EventSourceFactory}.
 *
 * <p>Multi-flavor distribution: each Docker image contains exactly one factory because exactly one
 * adapter is included via the Maven build profile. Witness-server expects to find one factory and
 * fails fast if zero or more than one are found in the classpath at startup.
 */
public interface EventSourceFactory {

    /** Adapter flavor identifier (e.g. {@code "kafka"}, {@code "postgres-cdc"}). */
    String flavorId();

    /** Create an {@link EventSource} from configuration. */
    EventSource create(SourceConfig config);
}
