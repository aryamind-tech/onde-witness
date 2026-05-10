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
import io.onde.witness.core.anchor.TimeAnchoringConfig;
import io.onde.witness.core.anchor.TimeAnchoringConfig.TsaEndpoint;
import io.onde.witness.core.resilience.ResilienceConfig;
import io.onde.witness.core.resilience.ResilienceConfig.RetryPolicy;
import java.time.Duration;
import java.util.List;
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
 *
 * # D50 — external time anchoring (RFC 3161). Optional; disabled when
 * # the stanza is absent. When enabled, the Witness emits an
 * # ExternalTimeAnchor lifecycle event onto the chain on every cadence
 * # tick.
 * time_anchoring:
 *   enabled: true
 *   tsa_endpoints:
 *     - url: "http://timestamp.digicert.com"
 *       identity: "DigiCert SHA-256 RSA4096 TSA"
 *     - url: "https://freetsa.org/tsr"
 *       identity: "FreeTSA"
 *   cadence: PT1H
 *   redundancy: 1
 * </pre>
 */
public record WitnessServerConfig(
        @JsonProperty("identity") IdentityConfig identity,
        @JsonProperty("log") String log,
        @JsonProperty("input") Map<String, Object> input,
        @JsonProperty("output") Map<String, Object> output,
        @JsonProperty("rotation") RotationConfig rotation,
        @JsonProperty("segment_rotation_utc_hour") Integer segmentRotationUtcHour,
        @JsonProperty("segment_max_bytes") Long segmentMaxBytes,
        @JsonProperty("time_anchoring") TimeAnchoringSection timeAnchoring,
        @JsonProperty("resilience") ResilienceSection resilience) {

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

    /**
     * Translate the YAML-side {@link ResilienceSection} into the witness-core {@link
     * ResilienceConfig}. Returns {@link ResilienceConfig#defaults()} when the YAML stanza is absent
     * or any sub-block is omitted (D54, prompt 09.05 — defaults are sensible for production;
     * advanced operators tune via the {@code resilience:} block).
     */
    public ResilienceConfig toResilienceConfig() {
        if (resilience == null) {
            return ResilienceConfig.defaults();
        }
        return new ResilienceConfig(resilience.toKafkaPollPolicy(), resilience.toS3WritePolicy());
    }

    /**
     * Translate the YAML-side {@link TimeAnchoringSection} into the witness-core {@link
     * TimeAnchoringConfig}. Returns {@link TimeAnchoringConfig#disabled()} when the YAML stanza is
     * absent or {@code enabled: false} (D50.3 — anchoring is opt-in; default behaviour unchanged).
     */
    public TimeAnchoringConfig toTimeAnchoringConfig() {
        if (timeAnchoring == null || !timeAnchoring.enabled()) {
            return TimeAnchoringConfig.disabled();
        }
        List<TsaEndpoint> endpoints =
                timeAnchoring.tsaEndpoints() == null
                        ? List.of()
                        : timeAnchoring.tsaEndpoints().stream()
                                .map(e -> new TsaEndpoint(e.url(), e.identity()))
                                .toList();
        Duration cadence =
                timeAnchoring.cadence() != null
                        ? timeAnchoring.cadence()
                        : TimeAnchoringConfig.DEFAULT_CADENCE;
        int redundancy =
                timeAnchoring.redundancy() != null
                        ? timeAnchoring.redundancy()
                        : TimeAnchoringConfig.DEFAULT_REDUNDANCY;
        return new TimeAnchoringConfig(true, endpoints, cadence, redundancy);
    }

    /**
     * YAML stanza for {@code resilience} (D54, prompt 09.05). All fields optional; absence routes
     * to {@link ResilienceConfig#defaults()}.
     *
     * <p>Example:
     *
     * <pre>
     * resilience:
     *   kafka_poll:
     *     max_attempts: 10
     *     initial_backoff_ms: 100
     *     max_backoff_ms: 5000
     *     attempt_timeout_ms: 30000
     *   s3_write:
     *     max_attempts: 5
     *     initial_backoff_ms: 500
     *     max_backoff_ms: 30000
     *     attempt_timeout_ms: 60000
     * </pre>
     */
    public record ResilienceSection(
            @JsonProperty("kafka_poll") RetrySection kafkaPoll,
            @JsonProperty("s3_write") RetrySection s3Write) {

        RetryPolicy toKafkaPollPolicy() {
            return kafkaPoll == null
                    ? ResilienceConfig.defaultKafkaPoll()
                    : kafkaPoll.merge(ResilienceConfig.defaultKafkaPoll());
        }

        RetryPolicy toS3WritePolicy() {
            return s3Write == null
                    ? ResilienceConfig.defaultS3Write()
                    : s3Write.merge(ResilienceConfig.defaultS3Write());
        }
    }

    /** Per-dependency retry knobs in YAML form. Any field omitted falls back to the default. */
    public record RetrySection(
            @JsonProperty("max_attempts") Integer maxAttempts,
            @JsonProperty("initial_backoff_ms") Long initialBackoffMs,
            @JsonProperty("max_backoff_ms") Long maxBackoffMs,
            @JsonProperty("attempt_timeout_ms") Long attemptTimeoutMs,
            @JsonProperty("multiplier") Double multiplier) {

        RetryPolicy merge(RetryPolicy fallback) {
            int attempts = maxAttempts != null ? maxAttempts : fallback.maxAttempts();
            Duration initial =
                    initialBackoffMs != null
                            ? Duration.ofMillis(initialBackoffMs)
                            : fallback.initialBackoff();
            Duration max =
                    maxBackoffMs != null ? Duration.ofMillis(maxBackoffMs) : fallback.maxBackoff();
            Duration timeout =
                    attemptTimeoutMs != null
                            ? Duration.ofMillis(attemptTimeoutMs)
                            : fallback.attemptTimeout();
            double mult = multiplier != null ? multiplier : fallback.multiplier();
            return new RetryPolicy(attempts, initial, max, timeout, mult);
        }
    }

    /** YAML stanza for {@code time_anchoring}. All fields optional in YAML. */
    public record TimeAnchoringSection(
            @JsonProperty("enabled") boolean enabled,
            @JsonProperty("tsa_endpoints") List<TsaEndpointSection> tsaEndpoints,
            @JsonProperty("cadence") Duration cadence,
            @JsonProperty("redundancy") Integer redundancy) {}

    /** YAML stanza for one entry of {@code tsa_endpoints}. */
    public record TsaEndpointSection(
            @JsonProperty("url") String url, @JsonProperty("identity") String identity) {}

    /**
     * Witness identity stanza. Carries the instance id and exactly one signing-key descriptor —
     * either a software PEM path ({@code signing_key_path}) or a PKCS#11 hardware-backed key
     * descriptor ({@code signing.type: pkcs11}, D52.2, prompt 09.16).
     *
     * <p>The two-shape design preserves backward compatibility: existing YAML files that ship only
     * {@code signing_key_path} continue to load. New deployments wire the {@code signing} stanza
     * with {@code type: pkcs11} to opt into hardware-backed signing.
     *
     * <p>Validation rule: exactly one of {@code signing_key_path} (legacy / software-default) or
     * {@code signing.type: pkcs11} must be present. {@code signing.type: software} on its own is
     * accepted and routes back to {@code signing_key_path}.
     */
    public record IdentityConfig(
            @JsonProperty("instance_id") String instanceId,
            @JsonProperty("signing_key_path") String signingKeyPath,
            @JsonProperty("signing") SigningConfig signing) {

        public IdentityConfig {
            Objects.requireNonNull(instanceId, "instance_id");
            if (instanceId.isBlank()) {
                throw new ConfigException("identity.instance_id must not be blank");
            }
            // Resolve which signing path is configured.
            boolean hasLegacyPath = signingKeyPath != null && !signingKeyPath.isBlank();
            String type = signing == null ? null : signing.type();
            boolean hasPkcs11 = "pkcs11".equalsIgnoreCase(type);
            boolean hasSoftwareViaSigning =
                    signing != null && (type == null || "software".equalsIgnoreCase(type));
            if (!hasLegacyPath && !hasPkcs11) {
                throw new ConfigException(
                        "identity must specify either signing_key_path (software) or"
                                + " signing.type: pkcs11 (HSM-backed)");
            }
            if (hasLegacyPath && hasPkcs11) {
                throw new ConfigException(
                        "identity cannot specify both signing_key_path and signing.type: pkcs11"
                                + " — pick one");
            }
            if (hasSoftwareViaSigning && !hasLegacyPath) {
                throw new ConfigException(
                        "identity.signing.type=software requires identity.signing_key_path");
            }
            if (hasPkcs11) {
                if (signing.pkcs11() == null) {
                    throw new ConfigException(
                            "identity.signing.type=pkcs11 requires the identity.signing.pkcs11"
                                    + " block");
                }
                signing.pkcs11().validate();
            }
        }

        /**
         * Backwards-compatible constructor for callers that pre-date the {@code signing} stanza.
         */
        public IdentityConfig(String instanceId, String signingKeyPath) {
            this(instanceId, signingKeyPath, null);
        }

        /** {@code true} iff this identity uses PKCS#11 hardware-backed signing (D52). */
        public boolean usesPkcs11() {
            return signing != null && "pkcs11".equalsIgnoreCase(signing.type());
        }

        /** Effective PKCS#11 block, or {@code null} if software signing is in effect. */
        public Pkcs11Block effectivePkcs11() {
            return usesPkcs11() ? signing.pkcs11() : null;
        }
    }

    /**
     * Signing-mode discriminator (D52.2). {@code type: software} maps to the legacy {@code
     * signing_key_path} path; {@code type: pkcs11} pulls the key handle from the HSM described in
     * the {@code pkcs11} block.
     */
    public record SigningConfig(
            @JsonProperty("type") String type, @JsonProperty("pkcs11") Pkcs11Block pkcs11) {}

    /**
     * PKCS#11 stanza (D52.2). All four fields are required when {@code signing.type: pkcs11}. The
     * PIN is sourced from the env var named by {@code pin_env} so secrets never live in YAML.
     */
    public record Pkcs11Block(
            @JsonProperty("library") String library,
            @JsonProperty("slot") Integer slot,
            @JsonProperty("pin_env") String pinEnv,
            @JsonProperty("key_alias") String keyAlias) {

        void validate() {
            if (library == null || library.isBlank()) {
                throw new ConfigException("identity.signing.pkcs11.library must be set");
            }
            if (slot == null || slot < 0) {
                throw new ConfigException(
                        "identity.signing.pkcs11.slot must be a non-negative integer");
            }
            if (pinEnv == null || pinEnv.isBlank()) {
                throw new ConfigException(
                        "identity.signing.pkcs11.pin_env must name an env var holding the PIN");
            }
            if (keyAlias == null || keyAlias.isBlank()) {
                throw new ConfigException("identity.signing.pkcs11.key_alias must be set");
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
