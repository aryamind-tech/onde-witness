/*
 * Copyright (c) 2026 Aryamind SARL. All rights reserved.
 *
 * This file is part of Onde commercial software.
 * Use is governed by the proprietary license at the repository root
 * (see LICENSE file). Commercial license terms apply.
 *
 * Unauthorized copying, distribution, modification, or use of this
 * file, via any medium, is strictly prohibited.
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
