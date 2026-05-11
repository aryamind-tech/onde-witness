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
package io.onde.witness.server.telemetry;

import java.util.Objects;
import java.util.UUID;

/**
 * Anonymous telemetry payload shape (07.02 Phase 5). Strictly metadata — no event payload data is
 * ever included. The audit-clause backstop: gives Aryamind visibility into deployment scale for
 * license compliance without requiring customer self-reporting accuracy.
 *
 * <p>Fields:
 *
 * <ul>
 *   <li>{@code instanceId} — UUIDv4 generated on first run. Persists across restarts when the
 *       operator preserves the witness data directory; otherwise a new id is minted.
 *   <li>{@code version} — witness build version (e.g. {@code 0.1.0-kafka}).
 *   <li>{@code topicCount} — number of Kafka topics (count only, never names).
 *   <li>{@code eventVolumeBucket} — logarithmic bucket of monthly event volume (e.g. {@code
 *       "1e3-1e4"}). Bucket boundaries match the license-tier brackets.
 *   <li>{@code errorCount} — runtime errors observed since process start (no payload data).
 * </ul>
 */
public record TelemetrySnapshot(
        UUID instanceId,
        String version,
        int topicCount,
        String eventVolumeBucket,
        long errorCount) {

    public TelemetrySnapshot {
        Objects.requireNonNull(instanceId, "instanceId");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(eventVolumeBucket, "eventVolumeBucket");
        if (topicCount < 0) {
            throw new IllegalArgumentException("topicCount must be >= 0");
        }
        if (errorCount < 0) {
            throw new IllegalArgumentException("errorCount must be >= 0");
        }
    }

    /**
     * Logarithmic bucket label used for {@code eventVolumeBucket}. Boundaries: {@code 0}, {@code
     * 1e3}, {@code 1e4}, {@code 1e5}, {@code 1e6}, {@code 1e7}, {@code 1e8}, {@code 1e9+}.
     */
    public static String bucketFor(long monthlyEvents) {
        if (monthlyEvents < 0) {
            throw new IllegalArgumentException("monthlyEvents must be >= 0");
        }
        if (monthlyEvents == 0) {
            return "0";
        }
        if (monthlyEvents < 1_000L) {
            return "0-1e3";
        }
        if (monthlyEvents < 10_000L) {
            return "1e3-1e4";
        }
        if (monthlyEvents < 100_000L) {
            return "1e4-1e5";
        }
        if (monthlyEvents < 1_000_000L) {
            return "1e5-1e6";
        }
        if (monthlyEvents < 10_000_000L) {
            return "1e6-1e7";
        }
        if (monthlyEvents < 100_000_000L) {
            return "1e7-1e8";
        }
        if (monthlyEvents < 1_000_000_000L) {
            return "1e8-1e9";
        }
        return "1e9+";
    }

    /** Render to a minimal JSON object suitable for the telemetry endpoint POST body. */
    public String toJson() {
        StringBuilder sb = new StringBuilder(160);
        sb.append('{');
        sb.append("\"instance_id\":\"").append(instanceId).append("\",");
        sb.append("\"version\":").append(quote(version)).append(',');
        sb.append("\"topic_count\":").append(topicCount).append(',');
        sb.append("\"event_volume_bucket\":").append(quote(eventVolumeBucket)).append(',');
        sb.append("\"error_count\":").append(errorCount);
        sb.append('}');
        return sb.toString();
    }

    private static String quote(String raw) {
        StringBuilder sb = new StringBuilder(raw.length() + 2);
        sb.append('"');
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    sb.append(c);
                    break;
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
