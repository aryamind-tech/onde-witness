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

/**
 * SPI for emitting an {@code ExternalTimeAnchor} event onto the producer's chain (D50.1, prompt
 * 09.14). The Witness pipeline supplies an implementation that builds the lifecycle event payload
 * (via {@code io.onde.protocol.lifecycle.ExternalTimeAnchorCodec}), wraps it in an {@code
 * OndeEvent} signed with the Witness identity, and feeds it through the existing event-emission
 * path so it lands on the chain like any other lifecycle leaf.
 *
 * <p>Tests stub this SPI with a list-collector to assert the correct number and shape of anchor
 * events without spinning up the full pipeline.
 */
@FunctionalInterface
public interface AnchorEmitter {

    /**
     * Emit one anchor event for the supplied chain head.
     *
     * @param chainHead 32-byte SHA-256 chain head bytes (the value the TSA token committed to)
     * @param token DER-encoded RFC 3161 TimeStampToken bytes returned by the TSA
     * @param tsaIdentity human-readable TSA identifier (matches the {@code tsa_identity} field on
     *     the {@code ExternalTimeAnchor} proto)
     * @param hlc HLC at the moment of anchor emission
     */
    void emitAnchor(byte[] chainHead, byte[] token, String tsaIdentity, long hlc);
}
