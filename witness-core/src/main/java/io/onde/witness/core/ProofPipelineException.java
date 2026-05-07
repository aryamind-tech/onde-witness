/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core;

/** Runtime failure during {@link ProofPipeline} processing. */
public class ProofPipelineException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ProofPipelineException(String message) {
        super(message);
    }

    public ProofPipelineException(String message, Throwable cause) {
        super(message, cause);
    }
}
