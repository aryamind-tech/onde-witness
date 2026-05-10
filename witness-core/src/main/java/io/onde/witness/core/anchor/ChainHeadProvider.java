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
 * SPI for sampling the current chain head. The Witness pipeline implements this against the live
 * {@code EventChainBuilder}; tests provide a fixed-value implementation.
 *
 * <p>{@link #currentHeadHash()} returns the 32-byte SHA-256 hash that the TSA token will commit to.
 * {@link #currentHlc()} returns the HLC stamped onto the emitted anchor event.
 */
public interface ChainHeadProvider {

    /** 32-byte SHA-256 chain-head bytes. Returns null when the chain has no events yet. */
    byte[] currentHeadHash();

    /** Current HLC value to use for the anchor event. */
    long currentHlc();
}
