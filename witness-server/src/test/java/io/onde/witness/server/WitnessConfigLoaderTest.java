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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WitnessConfigLoaderTest {

    @TempDir Path tempDir;

    private static final String FULL_YAML =
            """
            identity:
              instance_id: prod-witness-01
              signing_key_path: /etc/onde/witness.key
            log: payments
            input:
              type: kafka
              bootstrap_servers: ["broker1:9092"]
              topics: ["payments"]
              consumer_group: onde-witness-payments
              starting_offset: earliest
            output:
              type: filesystem
              path: /var/lib/onde-witness/output
            rotation:
              interval: PT1H
              max_event_count: 10000
              max_size_mb: 100
            """;

    @Test
    void loadsCompleteConfig() throws Exception {
        Path file = writeYaml(FULL_YAML);

        WitnessServerConfig config = new WitnessConfigLoader().load(file);

        assertThat(config.log()).isEqualTo("payments");
        assertThat(config.identity().instanceId()).isEqualTo("prod-witness-01");
        assertThat(config.identity().signingKeyPath()).isEqualTo("/etc/onde/witness.key");
        assertThat(config.inputType()).isEqualTo("kafka");
        assertThat(config.input()).containsEntry("consumer_group", "onde-witness-payments");
        assertThat(config.outputType()).isEqualTo("filesystem");
        assertThat(config.output()).containsEntry("path", "/var/lib/onde-witness/output");
        assertThat(config.rotation().interval()).isEqualTo(Duration.ofHours(1));
        assertThat(config.rotation().maxEventCount()).isEqualTo(10_000L);
        assertThat(config.rotation().maxSizeMb()).isEqualTo(100L);
    }

    @Test
    void translatesToRotationPolicyConvertingMbToBytes() throws Exception {
        Path file = writeYaml(FULL_YAML);
        WitnessServerConfig config = new WitnessConfigLoader().load(file);

        var policy = config.toRotationPolicy();
        assertThat(policy.interval()).isEqualTo(Duration.ofHours(1));
        assertThat(policy.maxEventCount()).isEqualTo(10_000L);
        assertThat(policy.maxSizeBytes()).isEqualTo(100L * 1024L * 1024L);
    }

    @Test
    void rejectsUnknownTopLevelField() throws Exception {
        Path file =
                writeYaml(
                        FULL_YAML
                                + """
                                surprise_field: value
                                """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("surprise_field");
    }

    @Test
    void rejectsBlankLog() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                          signing_key_path: /tmp/k
                        log: ""
                        input: { type: kafka }
                        output: { type: filesystem, path: /tmp }
                        rotation: { interval: PT1H, max_event_count: 0, max_size_mb: 0 }
                        """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("log");
    }

    @Test
    void rejectsMissingInputType() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                          signing_key_path: /tmp/k
                        log: payments
                        input: { bootstrap_servers: ["b"] }
                        output: { type: filesystem, path: /tmp }
                        rotation: { interval: PT1H, max_event_count: 0, max_size_mb: 0 }
                        """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("input.type");
    }

    @Test
    void rejectsMissingOutputType() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                          signing_key_path: /tmp/k
                        log: payments
                        input: { type: kafka }
                        output: { path: /tmp }
                        rotation: { interval: PT1H, max_event_count: 0, max_size_mb: 0 }
                        """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("output.type");
    }

    @Test
    void rejectsRotationWithNoBound() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                          signing_key_path: /tmp/k
                        log: payments
                        input: { type: kafka }
                        output: { type: filesystem, path: /tmp }
                        rotation:
                          max_event_count: 0
                          max_size_mb: 0
                        """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("rotation");
    }

    @Test
    void rejectsNegativeRotationCount() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                          signing_key_path: /tmp/k
                        log: payments
                        input: { type: kafka }
                        output: { type: filesystem, path: /tmp }
                        rotation:
                          interval: PT1H
                          max_event_count: -5
                          max_size_mb: 0
                        """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("max_event_count");
    }

    @Test
    void missingFileSurfacesAsConfigException() {
        Path missing = tempDir.resolve("nope.yaml");
        assertThatThrownBy(() -> new WitnessConfigLoader().load(missing))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Failed to read");
    }

    // ---- D52 / 09.16: PKCS#11 identity config tests --------------------------------------------

    @Test
    void loadsPkcs11IdentityStanza() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: prod-witness-hsm-1
                          signing:
                            type: pkcs11
                            pkcs11:
                              library: /usr/lib/softhsm/libsofthsm2.so
                              slot: 0
                              pin_env: HSM_PIN
                              key_alias: onde-producer-key
                        log: payments
                        input: { type: kafka }
                        output: { type: filesystem, path: /tmp }
                        rotation: { interval: PT1H, max_event_count: 0, max_size_mb: 0 }
                        """);

        WitnessServerConfig config = new WitnessConfigLoader().load(file);

        assertThat(config.identity().instanceId()).isEqualTo("prod-witness-hsm-1");
        assertThat(config.identity().usesPkcs11()).isTrue();
        assertThat(config.identity().signingKeyPath()).isNull();
        assertThat(config.identity().effectivePkcs11().library())
                .isEqualTo("/usr/lib/softhsm/libsofthsm2.so");
        assertThat(config.identity().effectivePkcs11().slot()).isZero();
        assertThat(config.identity().effectivePkcs11().pinEnv()).isEqualTo("HSM_PIN");
        assertThat(config.identity().effectivePkcs11().keyAlias()).isEqualTo("onde-producer-key");
    }

    @Test
    void rejectsBothSigningKeyPathAndPkcs11() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                          signing_key_path: /tmp/k
                          signing:
                            type: pkcs11
                            pkcs11:
                              library: /usr/lib/softhsm/libsofthsm2.so
                              slot: 0
                              pin_env: HSM_PIN
                              key_alias: a
                        log: payments
                        input: { type: kafka }
                        output: { type: filesystem, path: /tmp }
                        rotation: { interval: PT1H, max_event_count: 0, max_size_mb: 0 }
                        """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("cannot specify both");
    }

    @Test
    void rejectsPkcs11WithoutPkcs11Block() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                          signing:
                            type: pkcs11
                        log: payments
                        input: { type: kafka }
                        output: { type: filesystem, path: /tmp }
                        rotation: { interval: PT1H, max_event_count: 0, max_size_mb: 0 }
                        """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("requires the identity.signing.pkcs11 block");
    }

    @Test
    void rejectsPkcs11BlockWithMissingFields() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                          signing:
                            type: pkcs11
                            pkcs11:
                              library: ""
                              slot: 0
                              pin_env: HSM_PIN
                              key_alias: a
                        log: payments
                        input: { type: kafka }
                        output: { type: filesystem, path: /tmp }
                        rotation: { interval: PT1H, max_event_count: 0, max_size_mb: 0 }
                        """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("library");
    }

    @Test
    void rejectsIdentityWithNeitherSigningKeyPathNorPkcs11() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                        log: payments
                        input: { type: kafka }
                        output: { type: filesystem, path: /tmp }
                        rotation: { interval: PT1H, max_event_count: 0, max_size_mb: 0 }
                        """);

        assertThatThrownBy(() -> new WitnessConfigLoader().load(file))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("signing_key_path");
    }

    @Test
    void resilienceBlockAbsentRoutesToDefaults() throws Exception {
        Path file = writeYaml(FULL_YAML);
        WitnessServerConfig config = new WitnessConfigLoader().load(file);
        var resilience = config.toResilienceConfig();
        assertThat(resilience.kafkaPoll().maxAttempts()).isEqualTo(10);
        assertThat(resilience.s3Write().maxAttempts()).isEqualTo(5);
    }

    @Test
    void resiliencePartialOverrideMergesWithDefaults() throws Exception {
        Path file =
                writeYaml(
                        FULL_YAML
                                + """
                                resilience:
                                  s3_write:
                                    max_attempts: 7
                                    attempt_timeout_ms: 90000
                                """);
        WitnessServerConfig config = new WitnessConfigLoader().load(file);
        var s3 = config.toResilienceConfig().s3Write();
        assertThat(s3.maxAttempts()).isEqualTo(7);
        assertThat(s3.attemptTimeout()).isEqualTo(Duration.ofSeconds(90));
        // Untouched fields keep their defaults.
        assertThat(s3.initialBackoff()).isEqualTo(Duration.ofMillis(500));
        // kafka_poll fully omitted — full defaults apply.
        var kafka = config.toResilienceConfig().kafkaPoll();
        assertThat(kafka.maxAttempts()).isEqualTo(10);
    }

    @Test
    void acceptsExplicitSoftwareTypeWithSigningKeyPath() throws Exception {
        Path file =
                writeYaml(
                        """
                        identity:
                          instance_id: w1
                          signing_key_path: /tmp/k
                          signing:
                            type: software
                        log: payments
                        input: { type: kafka }
                        output: { type: filesystem, path: /tmp }
                        rotation: { interval: PT1H, max_event_count: 0, max_size_mb: 0 }
                        """);

        WitnessServerConfig config = new WitnessConfigLoader().load(file);
        assertThat(config.identity().usesPkcs11()).isFalse();
        assertThat(config.identity().signingKeyPath()).isEqualTo("/tmp/k");
    }

    private Path writeYaml(String body) throws Exception {
        Path file = tempDir.resolve("witness.yaml");
        Files.writeString(file, body, StandardCharsets.UTF_8);
        return file;
    }
}
