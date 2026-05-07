/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/**
 * Marker for the {@link EventSource} configuration shape. Concrete shape varies by adapter (Kafka
 * brokers + topic + group id, Postgres CDC slot name, etc.). Each adapter ships its own {@link
 * SourceConfig} subtype and parses the YAML {@code input:} block via its {@link
 * EventSourceFactory#parseConfig}.
 */
public interface SourceConfig {

    /**
     * Source type identifier matching the YAML {@code input.type} field ({@code "kafka"}, {@code
     * "postgres-cdc"}, ...).
     */
    String type();
}
