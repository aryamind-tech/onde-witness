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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.resilience.ResilienceConfig;
import io.onde.witness.core.resilience.ResilientProofWriter;
import io.onde.witness.core.resilience.WitnessMetrics;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Integration-style test of {@link ResilientProofWriter} wrapping an {@link S3ProofWriter} backed
 * by a mocked {@link S3Client}. Mirrors prompt 09.05 §7 acceptance examples without requiring
 * LocalStack or real S3.
 */
class ResilientS3ProofWriterTest {

    @Test
    void retriesOnS3FiveHundredAndEventuallySucceeds() throws IOException {
        S3Client mockClient = mock(S3Client.class);
        AtomicInteger calls = new AtomicInteger();
        when(mockClient.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenAnswer(
                        invocation -> {
                            int n = calls.incrementAndGet();
                            if (n < 3) {
                                throw S3Exception.builder()
                                        .message("InternalError")
                                        .statusCode(503)
                                        .awsErrorDetails(
                                                AwsErrorDetails.builder()
                                                        .errorCode("InternalError")
                                                        .build())
                                        .build();
                            }
                            return PutObjectResponse.builder().build();
                        });

        S3ProofWriter inner = new S3ProofWriter(mockClient, "bucket", "");
        CountingMetrics metrics = new CountingMetrics();
        try (ProofWriter writer = new ResilientProofWriter(inner, fastPolicy(5), metrics)) {
            writer.write("k.owp", new byte[] {1, 2, 3});
        }

        verify(mockClient, times(3)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        assertThat(metrics.count("onde_witness_s3_write_retries_total")).isEqualTo(2);
        assertThat(metrics.count("onde_witness_s3_write_failures_total")).isZero();
    }

    @Test
    void doesNotRetryOnS3FourHundred() {
        S3Client mockClient = mock(S3Client.class);
        when(mockClient.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(
                        S3Exception.builder()
                                .message("AccessDenied")
                                .statusCode(403)
                                .awsErrorDetails(
                                        AwsErrorDetails.builder().errorCode("AccessDenied").build())
                                .build());

        S3ProofWriter inner = new S3ProofWriter(mockClient, "bucket", "");
        CountingMetrics metrics = new CountingMetrics();
        try (ProofWriter writer = new ResilientProofWriter(inner, fastPolicy(5), metrics)) {
            assertThatThrownBy(() -> writer.write("k.owp", new byte[] {1}))
                    .isInstanceOf(IOException.class);
        } catch (IOException ioe) {
            // close() can also raise IOException — fine for this test.
        }
        verify(mockClient, times(1)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
        assertThat(metrics.count("onde_witness_s3_write_failures_total")).isEqualTo(1);
        assertThat(metrics.count("onde_witness_s3_write_retries_total")).isZero();
    }

    @Test
    void exhaustsRetryBudgetOnPersistentS3Failure() throws IOException {
        S3Client mockClient = mock(S3Client.class);
        when(mockClient.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(
                        S3Exception.builder()
                                .message("ServiceUnavailable")
                                .statusCode(503)
                                .awsErrorDetails(
                                        AwsErrorDetails.builder()
                                                .errorCode("ServiceUnavailable")
                                                .build())
                                .build());

        S3ProofWriter inner = new S3ProofWriter(mockClient, "bucket", "");
        CountingMetrics metrics = new CountingMetrics();
        try (ProofWriter writer =
                new ResilientProofWriter(
                        inner,
                        new ResilienceConfig.RetryPolicy(
                                3,
                                Duration.ofMillis(1),
                                Duration.ofMillis(5),
                                Duration.ofSeconds(2),
                                2.0d),
                        metrics)) {
            assertThatThrownBy(() -> writer.write("k.owp", new byte[] {1}))
                    .isInstanceOf(IOException.class);
        }
        verify(mockClient, atLeast(3))
                .putObject(any(PutObjectRequest.class), any(RequestBody.class));
        assertThat(metrics.count("onde_witness_s3_write_retries_total")).isEqualTo(2);
        assertThat(metrics.count("onde_witness_s3_write_failures_total")).isEqualTo(1);
    }

    private static ResilienceConfig.RetryPolicy fastPolicy(int maxAttempts) {
        return new ResilienceConfig.RetryPolicy(
                maxAttempts,
                Duration.ofMillis(1),
                Duration.ofMillis(5),
                Duration.ofSeconds(2),
                2.0d);
    }

    /** Trivial in-memory counter for assertions. */
    private static final class CountingMetrics implements WitnessMetrics {
        private final ConcurrentMap<String, AtomicInteger> counters = new ConcurrentHashMap<>();

        @Override
        public void increment(String counterName) {
            counters.computeIfAbsent(counterName, k -> new AtomicInteger()).incrementAndGet();
        }

        int count(String name) {
            AtomicInteger c = counters.get(name);
            return c == null ? 0 : c.get();
        }
    }
}
