/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/**
 * Configuration for the active output destination.
 *
 * <p>Concrete shape varies by output type. Implementations down-cast or use type- specific
 * accessors. Real shape lands in week-6 sub-prompt 06.02b.
 */
public interface OutputConfig {

    /**
     * Output type identifier matching the YAML config field (e.g. {@code "filesystem"}, {@code
     * "s3"}, {@code "gcs"}).
     */
    String type();
}
