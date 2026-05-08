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

import io.onde.verify.OwpFile;
import io.onde.verify.OwpFileReader;
import io.onde.verify.OwpVerifier;
import io.onde.verify.VerificationReport;
import io.onde.witness.core.EventSource;
import io.onde.witness.core.EventSourceFactory;
import io.onde.witness.core.OffsetCommittable;
import io.onde.witness.core.OutputConfig;
import io.onde.witness.core.ProofPipeline;
import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.ProofWriterFactory;
import io.onde.witness.core.SourceConfig;
import io.onde.witness.core.WitnessIdentity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * End-to-end integration test: Kafka → Witness → filesystem .owp → OwpVerifier.
 *
 * <p>The test mirrors the wiring {@link WitnessServerApplication#run(Path)} performs (YAML →
 * SpiResolver → IdentityLoader → factories → ProofPipeline) but drives the source's start/stop
 * directly so the test can shut down cleanly without {@link System#exit}. Verification uses the
 * {@code onde-verify} library in-process — the same code that backs the {@code onde-verify} CLI —
 * which is what an external auditor runs against the emitted bytes.
 *
 * <p>Tagged {@code integration} so dev loops can run unit-only via {@code mvn test
 * -Dgroups='!integration'}. Requires Docker.
 */
@Tag("integration")
class WitnessEndToEndTest {

    private static KafkaContainer kafka;

    @TempDir static Path tempDir;

    @BeforeAll
    static void startKafka() {
        kafka =
                new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"))
                        .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "true");
        kafka.start();
    }

    @AfterAll
    static void stopKafka() {
        if (kafka != null) {
            kafka.stop();
        }
    }

    @Test
    void endToEndKafkaToFilesystemToVerify() throws Exception {
        String topic = "test-payments-" + System.nanoTime();
        Path outputDir = Files.createDirectories(tempDir.resolve("output-happy"));
        Path keyFile = writeFreshSigningKey(tempDir.resolve("witness-happy.key"));
        Path configFile = tempDir.resolve("witness-happy.yaml");
        Files.writeString(
                configFile,
                """
                identity:
                  instance_id: e2e-test-witness
                  signing_key_path: %s
                log: payments
                input:
                  type: kafka
                  bootstrap_servers: ["%s"]
                  topics: ["%s"]
                  consumer_group: e2e-test-%d
                  starting_offset: earliest
                output:
                  type: filesystem
                  path: %s
                rotation:
                  max_event_count: 50
                  max_size_mb: 0
                """
                        .formatted(
                                keyFile,
                                kafka.getBootstrapServers(),
                                topic,
                                System.nanoTime(),
                                outputDir));

        // Wire the same component graph WitnessServerApplication.run() builds.
        WitnessServerConfig config = new WitnessConfigLoader().load(configFile);
        SpiResolver spi = new SpiResolver();
        EventSourceFactory inputFactory = spi.resolveInputFactory();
        ProofWriterFactory outputFactory = spi.resolveOutputFactory(config.outputType());
        WitnessIdentity identity = IdentityLoader.load(config.identity());
        SourceConfig sourceConfig = inputFactory.parseConfig(config.input());
        OutputConfig outputConfig = outputFactory.parseConfig(config.output());

        try (EventSource source = inputFactory.create(sourceConfig);
                ProofWriter writer = outputFactory.create(outputConfig)) {
            ProofPipeline pipeline =
                    new ProofPipeline(
                            identity,
                            writer,
                            config.toRotationPolicy(),
                            config.log(),
                            durableHlc -> {
                                if (source instanceof OffsetCommittable c) {
                                    c.commitDurable(durableHlc);
                                }
                            });

            Thread sourceThread =
                    new Thread(() -> source.start(pipeline::onEvent), "test-witness-source");
            sourceThread.start();
            try {
                // Give the consumer time to subscribe before producing.
                Thread.sleep(2_000);
                produce(topic, 100);
                // Two count-based rotations (50 each) need to land — wait for
                // the .owp files to flush.
                waitForFileCount(outputDir, 2, 30_000);
            } finally {
                source.close();
                sourceThread.join(10_000);
                pipeline.close();
            }
        }

        List<Path> owpFiles = listOwp(outputDir);
        assertThat(owpFiles)
                .as("100 events / 50 per file → 2 .owp files")
                .hasSizeGreaterThanOrEqualTo(2);

        long totalEvents = 0;
        for (Path owp : owpFiles) {
            OwpFile parsed = OwpFileReader.read(owp);
            VerificationReport report = OwpVerifier.verify(parsed);
            assertThat(report.result())
                    .as("verification of %s", owp.getFileName())
                    .isEqualTo(VerificationReport.Result.VERIFIED);
            totalEvents += report.subject().getEventCount();
        }
        assertThat(totalEvents).isEqualTo(100L);
    }

    @Test
    void tamperedFileFailsVerification() throws Exception {
        String topic = "test-tamper-" + System.nanoTime();
        Path outputDir = Files.createDirectories(tempDir.resolve("output-tamper"));
        Path keyFile = writeFreshSigningKey(tempDir.resolve("witness-tamper.key"));
        Path configFile = tempDir.resolve("witness-tamper.yaml");
        Files.writeString(
                configFile,
                """
                identity:
                  instance_id: e2e-tamper-witness
                  signing_key_path: %s
                log: payments
                input:
                  type: kafka
                  bootstrap_servers: ["%s"]
                  topics: ["%s"]
                  consumer_group: e2e-tamper-%d
                  starting_offset: earliest
                output:
                  type: filesystem
                  path: %s
                rotation:
                  max_event_count: 25
                  max_size_mb: 0
                """
                        .formatted(
                                keyFile,
                                kafka.getBootstrapServers(),
                                topic,
                                System.nanoTime(),
                                outputDir));

        WitnessServerConfig config = new WitnessConfigLoader().load(configFile);
        SpiResolver spi = new SpiResolver();
        EventSourceFactory inputFactory = spi.resolveInputFactory();
        ProofWriterFactory outputFactory = spi.resolveOutputFactory(config.outputType());
        WitnessIdentity identity = IdentityLoader.load(config.identity());
        SourceConfig sourceConfig = inputFactory.parseConfig(config.input());
        OutputConfig outputConfig = outputFactory.parseConfig(config.output());

        try (EventSource source = inputFactory.create(sourceConfig);
                ProofWriter writer = outputFactory.create(outputConfig)) {
            ProofPipeline pipeline =
                    new ProofPipeline(
                            identity, writer, config.toRotationPolicy(), config.log(), null);

            Thread t = new Thread(() -> source.start(pipeline::onEvent), "test-tamper-source");
            t.start();
            try {
                Thread.sleep(2_000);
                produce(topic, 25);
                waitForFileCount(outputDir, 1, 30_000);
            } finally {
                source.close();
                t.join(10_000);
                pipeline.close();
            }
        }

        Path owp = listOwp(outputDir).get(0);
        // Flip a byte well past the cbor header so we hit either the proto
        // payload or the signed region — the verifier must catch either.
        byte[] bytes = Files.readAllBytes(owp);
        int target = Math.min(bytes.length - 1, 200);
        bytes[target] = (byte) (bytes[target] ^ 0xFF);
        Files.write(owp, bytes);

        VerificationReport report;
        try {
            report = OwpVerifier.verify(OwpFileReader.read(owp));
        } catch (Exception parseError) {
            // Tampered bytes can defeat the file's CBOR/proto parser before
            // the cryptographic checks run — that's still a successful
            // tamper detection from the auditor's perspective.
            return;
        }
        assertThat(report.result()).isNotEqualTo(VerificationReport.Result.VERIFIED);
    }

    // ---- helpers ----

    private static Path writeFreshSigningKey(Path keyFile) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
        KeyPair kp = kpg.generateKeyPair();
        String base64 = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        StringBuilder pem = new StringBuilder("-----BEGIN PRIVATE KEY-----\n");
        for (int i = 0; i < base64.length(); i += 64) {
            pem.append(base64, i, Math.min(i + 64, base64.length())).append('\n');
        }
        pem.append("-----END PRIVATE KEY-----\n");
        Files.writeString(keyFile, pem, StandardCharsets.UTF_8);
        return keyFile;
    }

    private static void produce(String topic, int count) {
        Properties props = new Properties();
        props.put("bootstrap.servers", kafka.getBootstrapServers());
        props.put("key.serializer", ByteArraySerializer.class.getName());
        props.put("value.serializer", ByteArraySerializer.class.getName());
        try (KafkaProducer<byte[], byte[]> producer = new KafkaProducer<>(props)) {
            for (int i = 0; i < count; i++) {
                String payload = String.format("{\"event_id\": %d, \"amount\": %d}", i, i * 10);
                producer.send(new ProducerRecord<>(topic, null, payload.getBytes()));
            }
            producer.flush();
        }
    }

    private static void waitForFileCount(Path dir, int target, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (listOwp(dir).size() >= target) {
                return;
            }
            Thread.sleep(200);
        }
    }

    private static List<Path> listOwp(Path dir) throws IOException {
        try (var s = Files.walk(dir)) {
            return s.filter(p -> p.toString().endsWith(".owp")).sorted().toList();
        }
    }
}
