/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/**
 * Marker for the {@link EventSource} configuration shape. Concrete shape varies by adapter (Kafka
 * brokers + topic + group id, Postgres CDC slot name + replication connection, etc.). Real schema
 * lands in week-6 sub-prompt 06.01.
 */
public interface SourceConfig {

    /** Adapter flavor identifier ("kafka", "postgres-cdc", ...). */
    String flavor();
}
