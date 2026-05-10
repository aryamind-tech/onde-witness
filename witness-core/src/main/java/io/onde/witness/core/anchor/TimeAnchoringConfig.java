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

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * External time anchoring configuration (D50.2, prompt 09.14). Loaded from the {@code
 * time_anchoring} stanza of the Witness/Store YAML config.
 *
 * <p>Disabled by default. When {@code enabled = false} the rest of the fields are ignored. When
 * enabled, the scheduler ({@link TimeAnchorScheduler}) ticks at {@code cadence} and requests an RFC
 * 3161 timestamp token from the first {@code redundancy} entries in {@code tsaEndpoints}.
 *
 * <p>Example YAML:
 *
 * <pre>
 * time_anchoring:
 *   enabled: true
 *   tsa_endpoints:
 *     - url: "http://timestamp.digicert.com"
 *       identity: "DigiCert SHA-256 RSA4096 TSA"
 *     - url: "https://freetsa.org/tsr"
 *       identity: "FreeTSA"
 *   cadence: PT1H   # ISO 8601 duration; default 1 hour
 *   redundancy: 1
 * </pre>
 */
public record TimeAnchoringConfig(
        boolean enabled, List<TsaEndpoint> tsaEndpoints, Duration cadence, int redundancy) {

    /** Default cadence per D50.3 — 1 hour. */
    public static final Duration DEFAULT_CADENCE = Duration.ofHours(1);

    /** Default redundancy — anchor against one TSA per cycle. */
    public static final int DEFAULT_REDUNDANCY = 1;

    public TimeAnchoringConfig {
        Objects.requireNonNull(tsaEndpoints, "tsaEndpoints");
        if (enabled && tsaEndpoints.isEmpty()) {
            throw new IllegalArgumentException(
                    "time_anchoring.tsa_endpoints must contain at least one entry when enabled");
        }
        if (cadence == null) {
            cadence = DEFAULT_CADENCE;
        }
        if (cadence.isNegative() || cadence.isZero()) {
            throw new IllegalArgumentException(
                    "time_anchoring.cadence must be positive, got " + cadence);
        }
        if (redundancy < 1) {
            redundancy = DEFAULT_REDUNDANCY;
        }
        if (redundancy > tsaEndpoints.size()) {
            // Cap to available TSAs — emit at most one anchor per configured endpoint per cycle.
            redundancy = tsaEndpoints.size();
        }
        tsaEndpoints = List.copyOf(tsaEndpoints);
    }

    /** Disabled instance — useful as the default when YAML omits the stanza. */
    public static TimeAnchoringConfig disabled() {
        return new TimeAnchoringConfig(false, List.of(), DEFAULT_CADENCE, DEFAULT_REDUNDANCY);
    }

    /** A single TSA endpoint. {@code identity} is operator-readable diagnostics only. */
    public record TsaEndpoint(String url, String identity) {
        public TsaEndpoint {
            Objects.requireNonNull(url, "url");
            Objects.requireNonNull(identity, "identity");
            if (url.isBlank()) {
                throw new IllegalArgumentException("tsa endpoint url must not be blank");
            }
        }
    }
}
