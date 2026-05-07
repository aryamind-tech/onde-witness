/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

import java.util.Map;

/**
 * SPI for adapter discovery. Each adapter module in {@code onde-adapters} registers a factory via
 * {@code META-INF/services/io.onde.witness.core.EventSourceFactory}.
 *
 * <p>Multi-flavor distribution: each Docker image contains exactly one factory because exactly one
 * adapter is included via the Maven build profile. {@code WitnessServerApplication} expects to find
 * one factory and fails fast if zero or more than one are found in the classpath at startup.
 */
public interface EventSourceFactory {

    /** Source type identifier matching the YAML {@code input.type} field. */
    String typeId();

    /**
     * Parse the raw YAML map under {@code input:} into a strongly-typed {@link SourceConfig}. Each
     * adapter knows its own field shape; the YAML loader delegates here so witness-server stays
     * adapter-agnostic.
     *
     * @throws IllegalArgumentException if required fields are missing or malformed.
     */
    SourceConfig parseConfig(Map<String, Object> raw);

    /** Create an {@link EventSource} from configuration. */
    EventSource create(SourceConfig config);
}
