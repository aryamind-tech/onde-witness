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
package io.onde.witness.core.anchor;

import io.onde.witness.core.anchor.TimeAnchoringConfig.TsaEndpoint;

/**
 * Adapter SPI for talking to an RFC 3161 trusted-timestamp authority (D50.3, prompt 09.14).
 *
 * <p>Production implementations (e.g. {@link HttpTsaClient}) POST a {@code TimeStampReq} (the RFC
 * 3161 request format) to the TSA endpoint with content type {@code application/timestamp-query}
 * and parse the {@code TimeStampResp} response. Tests stub this interface directly so the
 * scheduler/witness emission path can be exercised without network.
 */
public interface TsaClient {

    /**
     * Request an RFC 3161 timestamp token from the supplied TSA endpoint over the SHA-256 digest of
     * the chain head.
     *
     * @param endpoint the TSA URL + identity per {@link TimeAnchoringConfig}
     * @param sha256ChainHead 32-byte SHA-256 hash of the chain head bytes (the value that the token
     *     will commit to in its {@code messageImprint})
     * @return DER-encoded TimeStampToken bytes (the same shape consumed by {@code
     *     io.onde.verify.anchor.Rfc3161AnchorVerifier})
     * @throws TsaClientException on transport failure or TSA refusal — caller is responsible for
     *     logging and continuing to the next configured endpoint per D50.3 (TSA failure must not
     *     block chain writes)
     */
    byte[] requestToken(TsaEndpoint endpoint, byte[] sha256ChainHead) throws TsaClientException;

    /** Wraps any exception from the TSA call so the scheduler can swallow it cleanly. */
    final class TsaClientException extends Exception {
        private static final long serialVersionUID = 1L;

        public TsaClientException(String message) {
            super(message);
        }

        public TsaClientException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
