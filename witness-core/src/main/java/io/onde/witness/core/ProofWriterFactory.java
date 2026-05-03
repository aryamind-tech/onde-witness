/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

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

    /** Create a {@link ProofWriter} from configuration. */
    ProofWriter create(OutputConfig config);
}
