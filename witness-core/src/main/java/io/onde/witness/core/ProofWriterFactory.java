/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

import java.util.Map;

/**
 * SPI for {@link ProofWriter} discovery. Each output destination implementation registers a factory
 * via {@code META-INF/services/io.onde.witness.core.ProofWriterFactory}.
 *
 * <p>Witness-server uses {@link java.util.ServiceLoader} at startup to find ALL factories in the
 * classpath (unlike {@link EventSourceFactory} which expects exactly one). The configured {@code
 * output.type} field then selects which factory is used to instantiate the active {@link
 * ProofWriter}.
 */
public interface ProofWriterFactory {

    /**
     * Output type identifier matching the YAML config field. Examples: {@code "filesystem"}, {@code
     * "s3"}, {@code "gcs"}, {@code "azure-blob"}.
     */
    String typeId();

    /**
     * Parse the raw YAML map under {@code output:} into a strongly-typed {@link OutputConfig}.
     * Mirrors {@link EventSourceFactory#parseConfig}.
     *
     * @throws IllegalArgumentException if required fields are missing or malformed.
     */
    OutputConfig parseConfig(Map<String, Object> raw);

    /** Create a {@link ProofWriter} from configuration. */
    ProofWriter create(OutputConfig config);
}
