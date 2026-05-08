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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.onde.witness.core.ProofWriter;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;

/**
 * Integration test for {@link S3ProofWriter} against a LocalStack S3 service.
 *
 * <p>Tagged {@code integration} so dev loops can run unit-only via {@code mvn test
 * -Dgroups='!integration'}. Requires Docker.
 */
@Tag("integration")
class S3ProofWriterIntegrationTest {

    private static final String BUCKET = "test-onde-witness";
    private static LocalStackContainer localstack;
    private static S3Client adminClient;

    @BeforeAll
    static void startLocalStack() {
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
    static void stop() {
        if (adminClient != null) {
            adminClient.close();
        }
        if (localstack != null) {
            localstack.stop();
        }
    }

    @Test
    void writeAndDownloadRoundTrip() throws Exception {
        try (ProofWriter writer = newWriter("round-trip/")) {
            writer.write("file-1.owp", "hello-onde".getBytes());
        }

        var listed =
                adminClient.listObjectsV2(
                        ListObjectsV2Request.builder()
                                .bucket(BUCKET)
                                .prefix("round-trip/")
                                .build());
        assertThat(listed.contents()).hasSize(1);
        String key = listed.contents().get(0).key();
        assertThat(key).isEqualTo("round-trip/file-1.owp");

        try (var stream =
                adminClient.getObject(GetObjectRequest.builder().bucket(BUCKET).key(key).build())) {
            byte[] downloaded = stream.readAllBytes();
            assertThat(downloaded).isEqualTo("hello-onde".getBytes());
        }
    }

    @Test
    void prefixIsPrependedToKeys() throws Exception {
        try (ProofWriter writer = newWriter("witness/2026/05/")) {
            writer.write("a/b.owp", new byte[] {1, 2, 3});
        }

        var listed =
                adminClient.listObjectsV2(
                        ListObjectsV2Request.builder()
                                .bucket(BUCKET)
                                .prefix("witness/2026/05/")
                                .build());
        assertThat(listed.contents())
                .extracting(o -> o.key())
                .containsExactly("witness/2026/05/a/b.owp");
    }

    @Test
    void writeToMissingBucketSurfacesIoException() throws Exception {
        Map<String, Object> raw = new HashMap<>();
        raw.put("bucket", "no-such-bucket");
        raw.put("region", localstack.getRegion());
        raw.put("endpoint_override", localstack.getEndpoint().toString());
        raw.put("access_key", localstack.getAccessKey());
        raw.put("secret_key", localstack.getSecretKey());

        S3ProofWriterFactory factory = new S3ProofWriterFactory();
        try (ProofWriter writer = factory.create(factory.parseConfig(raw))) {
            assertThatThrownBy(() -> writer.write("k.owp", "x".getBytes()))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("no-such-bucket");
        } catch (NoSuchBucketException e) {
            // SDK may surface as NoSuchBucketException at close — also acceptable.
        }
    }

    private ProofWriter newWriter(String prefix) {
        Map<String, Object> raw = new HashMap<>();
        raw.put("bucket", BUCKET);
        raw.put("prefix", prefix);
        raw.put("region", localstack.getRegion());
        raw.put("endpoint_override", localstack.getEndpoint().toString());
        raw.put("access_key", localstack.getAccessKey());
        raw.put("secret_key", localstack.getSecretKey());
        S3ProofWriterFactory factory = new S3ProofWriterFactory();
        return factory.create(factory.parseConfig(raw));
    }
}
