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
package io.onde.witness.sink.s3;

import static org.assertj.core.api.Assertions.assertThat;

import io.onde.adapters.kafka.KafkaEventSource;
import io.onde.adapters.kafka.KafkaSourceConfig;
import io.onde.verify.OwpFile;
import io.onde.verify.OwpFileReader;
import io.onde.verify.OwpVerifier;
import io.onde.verify.VerificationReport;
import io.onde.witness.core.OffsetCommittable;
import io.onde.witness.core.ProofPipeline;
import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.RotationPolicy;
import io.onde.witness.core.WitnessIdentity;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * End-to-end integration test: Kafka → ProofPipeline → S3ProofWriter → LocalStack S3 → download →
 * OwpVerifier.
 *
 * <p>This test lives in {@code witness-sink-s3} so the dependency footprint stays narrow: the full
 * YAML config loading path is already exercised by {@code WitnessEndToEndTest} in {@code
 * witness-server}; here the focus is the S3-specific output sink. The pipeline components are wired
 * directly so the test stays inside the {@code witness-sink-s3 → witness-core /
 * adapters-kafka-bridge} dependency direction (no inverse {@code witness-server} dep).
 *
 * <p>Tagged {@code integration}; requires Docker.
 */
@Tag("integration")
class WitnessS3EndToEndTest {

    private static final String BUCKET = "test-onde-witness-e2e";
    private static final String PREFIX = "onde-witness/2026/05/";

    private static KafkaContainer kafka;
    private static LocalStackContainer localstack;
    private static S3Client adminClient;

    @TempDir static Path tempDir;

    @BeforeAll
    static void startContainers() throws Exception {
        kafka =
                new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"))
                        .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "true");
        kafka.start();

        localstack =
                new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.0"))
                        .withServices(LocalStackContainer.Service.S3);
        localstack.start();

        adminClient =
                S3Client.builder()
                        .endpointOverride(localstack.getEndpoint())
                        .region(Region.of(localstack.getRegion()))
                        .credentialsProvider(
                                StaticCredentialsProvider.create(
                                        AwsBasicCredentials.create(
                                                localstack.getAccessKey(),
                                                localstack.getSecretKey())))
                        .build();
        adminClient.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
    }

    @AfterAll
    static void stopContainers() {
        if (adminClient != null) {
            adminClient.close();
        }
        if (localstack != null) {
            localstack.stop();
        }
        if (kafka != null) {
            kafka.stop();
        }
    }

    @Test
    void endToEndKafkaToS3ToVerify() throws Exception {
        String topic = "test-payments-s3-" + System.nanoTime();
        WitnessIdentity identity = freshIdentity("e2e-s3-test-witness");

        KafkaSourceConfig kafkaConfig =
                new KafkaSourceConfig(
                        List.of(kafka.getBootstrapServers()),
                        List.of(topic),
                        "e2e-s3-" + System.nanoTime(),
                        KafkaSourceConfig.StartingOffset.EARLIEST,
                        Map.of(),
                        500,
                        100);

        Map<String, Object> rawS3 = new HashMap<>();
        rawS3.put("bucket", BUCKET);
        rawS3.put("prefix", PREFIX);
        rawS3.put("region", localstack.getRegion());
        rawS3.put("endpoint_override", localstack.getEndpoint().toString());
        rawS3.put("access_key", localstack.getAccessKey());
        rawS3.put("secret_key", localstack.getSecretKey());
        S3ProofWriterFactory s3Factory = new S3ProofWriterFactory();

        try (KafkaEventSource source = new KafkaEventSource(kafkaConfig);
                ProofWriter writer = s3Factory.create(s3Factory.parseConfig(rawS3))) {
            ProofPipeline pipeline =
                    new ProofPipeline(
                            identity,
                            writer,
                            RotationPolicy.byCount(50),
                            "payments",
                            durableHlc -> {
                                if (source instanceof OffsetCommittable c) {
                                    c.commitDurable(durableHlc);
                                }
                            });

            Thread sourceThread =
                    new Thread(() -> source.start(pipeline::onEvent), "test-witness-s3-source");
            sourceThread.start();
            try {
                Thread.sleep(2_000);
                produce(topic, 100);
                waitForObjects(PREFIX, 2, 30_000);
            } finally {
                source.close();
                sourceThread.join(10_000);
                pipeline.close();
            }
        }

        List<S3Object> objects = listPrefix(PREFIX);
        assertThat(objects)
                .as("100 events / 50 per file → 2 .owp objects under %s", PREFIX)
                .hasSizeGreaterThanOrEqualTo(2);
        assertThat(objects).allMatch(o -> o.key().startsWith(PREFIX));
        assertThat(objects).allMatch(o -> o.key().endsWith(".owp"));

        long totalEvents = 0;
        for (S3Object obj : objects) {
            Path local = tempDir.resolve(obj.key().replace('/', '_'));
            try (var stream =
                    adminClient.getObject(
                            GetObjectRequest.builder().bucket(BUCKET).key(obj.key()).build())) {
                Files.copy(stream, local);
            }
            OwpFile parsed = OwpFileReader.read(local);
            VerificationReport report = OwpVerifier.verify(parsed);
            assertThat(report.result())
                    .as("verification of %s", obj.key())
                    .isEqualTo(VerificationReport.Result.VERIFIED);
            totalEvents += report.subject().getEventCount();
        }
        assertThat(totalEvents).isEqualTo(100L);
    }

    // ---- helpers ----

    private static WitnessIdentity freshIdentity(String instanceId) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
        KeyPair kp = kpg.generateKeyPair();
        return new WitnessIdentity(instanceId, kp.getPrivate(), kp.getPublic());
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

    private static void waitForObjects(String prefix, int target, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (listPrefix(prefix).size() >= target) {
                return;
            }
            Thread.sleep(200);
        }
    }

    private static List<S3Object> listPrefix(String prefix) {
        return adminClient
                .listObjectsV2(ListObjectsV2Request.builder().bucket(BUCKET).prefix(prefix).build())
                .contents();
    }
}
