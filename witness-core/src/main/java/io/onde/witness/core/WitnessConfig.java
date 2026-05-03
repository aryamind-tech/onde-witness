/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/**
 * Top-level configuration aggregator. Combines an {@link SourceConfig} (input adapter) and an
 * {@link OutputConfig} (output destination) into the single object that {@link ProofPipeline}
 * consumes.
 *
 * <p>Real fields land in week-6 sub-prompt 06.03 alongside the YAML loader.
 */
public interface WitnessConfig {

    SourceConfig source();

    OutputConfig output();
}
