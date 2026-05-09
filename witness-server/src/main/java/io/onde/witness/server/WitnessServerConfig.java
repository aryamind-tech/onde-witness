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
package io.onde.witness.server;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.onde.witness.core.RotationPolicy;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * Root configuration for a Witness deployment. Loaded from YAML by {@link WitnessConfigLoader}.
 *
 * <p>Example:
 *
 * <pre>
 * identity:
 *   instance_id: prod-witness-01
 *   signing_key_path: /etc/onde/witness.key
 *
 * log: payments
 *
 * input:
 *   type: kafka
 *   bootstrap_servers: ["broker1:9092"]
 *   topics: ["payments"]
 *   consumer_group: onde-witness-payments
 *   starting_offset: earliest
 *
 * output:
 *   type: filesystem
 *   path: /var/lib/onde-witness/output
 *
 * rotation:
 *   interval: PT1H            # ISO-8601 duration; null/absent disables
 *   max_event_count: 10000    # 0 disables
 *   max_size_mb: 100          # 0 disables
 *
 * # D43 — mirrors of OndeNodeServerConfig.segmentRotationUtcHour /
 * # segmentMaxBytes. Optional; defaults match the producer side
 * # (00:00 UTC, 128 MiB) so configs that omit them stay aligned.
 * segment_rotation_utc_hour: 0
 * segment_max_bytes: 134217728
 * </pre>
 */
public record WitnessServerConfig(
        @JsonProperty("identity") IdentityConfig identity,
        @JsonProperty("log") String log,
        @JsonProperty("input") Map<String, Object> input,
        @JsonProperty("output") Map<String, Object> output,
        @JsonProperty("rotation") RotationConfig rotation,
        @JsonProperty("segment_rotation_utc_hour") Integer segmentRotationUtcHour,
        @JsonProperty("segment_max_bytes") Long segmentMaxBytes) {

    /**
     * Defaults mirror {@code OndeNodeServerConfig.DEFAULT_SEGMENT_ROTATION_UTC_HOUR} and {@code
     * DEFAULT_SEGMENT_MAX_BYTES} in onde-store. Kept as local constants so onde-witness does not
     * depend on onde-store; the source-of-truth pairing is documented in {@code
     * onde/docs/SPEC_DECISIONS.md} D43.
     */
    public static final int DEFAULT_SEGMENT_ROTATION_UTC_HOUR = 0;

    public static final long DEFAULT_SEGMENT_MAX_BYTES = 134_217_728L;
    public static final long MIN_SEGMENT_MAX_BYTES = 1_048_576L;

    public WitnessServerConfig {
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(log, "log");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(rotation, "rotation");
        if (log.isBlank()) {
            throw new ConfigException("config.log must not be blank");
        }
        if (!(input.get("type") instanceof String) || ((String) input.get("type")).isBlank()) {
            throw new ConfigException("config.input.type must be set");
        }
        if (!(output.get("type") instanceof String) || ((String) output.get("type")).isBlank()) {
            throw new ConfigException("config.output.type must be set");
        }
        if (segmentRotationUtcHour != null
                && (segmentRotationUtcHour < 0 || segmentRotationUtcHour > 23)) {
            throw new ConfigException(
                    "segment_rotation_utc_hour must be 0..23, got " + segmentRotationUtcHour);
        }
        if (segmentMaxBytes != null && segmentMaxBytes <= MIN_SEGMENT_MAX_BYTES) {
            throw new ConfigException(
                    "segment_max_bytes must be > "
                            + MIN_SEGMENT_MAX_BYTES
                            + " (1 MiB), got "
                            + segmentMaxBytes);
        }
    }

    /** Effective UTC hour-of-day for D43 segment rotation, defaulting when YAML omits the field. */
    public int effectiveSegmentRotationUtcHour() {
        return segmentRotationUtcHour != null
                ? segmentRotationUtcHour
                : DEFAULT_SEGMENT_ROTATION_UTC_HOUR;
    }

    /** Effective soft-cap on segment size in bytes, defaulting when YAML omits the field. */
    public long effectiveSegmentMaxBytes() {
        return segmentMaxBytes != null ? segmentMaxBytes : DEFAULT_SEGMENT_MAX_BYTES;
    }

    /** Convenience accessor for the {@code input.type} discriminator. */
    public String inputType() {
        return (String) input.get("type");
    }

    /** Convenience accessor for the {@code output.type} discriminator. */
    public String outputType() {
        return (String) output.get("type");
    }

    /**
     * Translate the YAML-side {@link RotationConfig} into a witness-core {@link RotationPolicy}.
     */
    public RotationPolicy toRotationPolicy() {
        return new RotationPolicy(
                rotation.interval(),
                rotation.maxEventCount(),
                rotation.maxSizeMb() * 1024L * 1024L);
    }

    /** Witness identity stanza. */
    public record IdentityConfig(
            @JsonProperty("instance_id") String instanceId,
            @JsonProperty("signing_key_path") String signingKeyPath) {

        public IdentityConfig {
            Objects.requireNonNull(instanceId, "instance_id");
            Objects.requireNonNull(signingKeyPath, "signing_key_path");
            if (instanceId.isBlank()) {
                throw new ConfigException("identity.instance_id must not be blank");
            }
            if (signingKeyPath.isBlank()) {
                throw new ConfigException("identity.signing_key_path must not be blank");
            }
        }
    }

    /**
     * Rotation stanza. Field semantics match {@link RotationPolicy}; the YAML side uses {@code
     * max_size_mb} for human readability while the witness-core record stores bytes.
     */
    public record RotationConfig(
            @JsonProperty("interval") Duration interval,
            @JsonProperty("max_event_count") long maxEventCount,
            @JsonProperty("max_size_mb") long maxSizeMb) {

        public RotationConfig {
            if (maxEventCount < 0) {
                throw new ConfigException("rotation.max_event_count must be >= 0");
            }
            if (maxSizeMb < 0) {
                throw new ConfigException("rotation.max_size_mb must be >= 0");
            }
            if (interval == null && maxEventCount == 0 && maxSizeMb == 0) {
                throw new ConfigException(
                        "rotation must have at least one bound (interval, max_event_count, or"
                                + " max_size_mb)");
            }
        }
    }
}
