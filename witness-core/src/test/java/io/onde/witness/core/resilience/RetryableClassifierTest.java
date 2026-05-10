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
package io.onde.witness.core.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link RetryableClassifier} (D54, prompt 09.05). */
class RetryableClassifierTest {

    @Test
    void networkExceptionsAreRetryable() {
        assertThat(RetryableClassifier.isRetryable(new SocketException("reset"))).isTrue();
        assertThat(RetryableClassifier.isRetryable(new InterruptedIOException("read"))).isTrue();
        assertThat(RetryableClassifier.isRetryable(new TimeoutException("slow"))).isTrue();
    }

    @Test
    void illegalArgumentIsFatal() {
        assertThat(RetryableClassifier.isRetryable(new IllegalArgumentException("bad config")))
                .isFalse();
    }

    @Test
    void nullPointerIsFatal() {
        assertThat(RetryableClassifier.isRetryable(new NullPointerException())).isFalse();
    }

    @Test
    void s3FiveHundredIsRetryable() {
        assertThat(RetryableClassifier.isRetryable(new FakeAwsException("InternalError", 503)))
                .isTrue();
    }

    @Test
    void s3TooManyRequestsIsRetryable() {
        assertThat(RetryableClassifier.isRetryable(new FakeAwsException("Slow down", 429)))
                .isTrue();
    }

    @Test
    void s3FourHundredOtherIsFatal() {
        // 4xx other than 429 — request is malformed / forbidden. Retrying is amplification.
        assertThat(RetryableClassifier.isRetryable(new FakeAwsException("Forbidden", 403)))
                .isFalse();
        assertThat(RetryableClassifier.isRetryable(new FakeAwsException("NoSuchBucket", 404)))
                .isFalse();
        assertThat(RetryableClassifier.isRetryable(new FakeAwsException("BadRequest", 400)))
                .isFalse();
    }

    @Test
    void retryableSuffixedExceptionIsRetryable() {
        Throwable t = new SomethingRetryableException("transient");
        assertThat(RetryableClassifier.isRetryable(t)).isTrue();
    }

    @Test
    void wrappedRetryableInIoExceptionIsRetryable() {
        IOException wrapped = new IOException("S3 putObject failed", new SocketException("reset"));
        assertThat(RetryableClassifier.isRetryable(wrapped)).isTrue();
    }

    @Test
    void wrappedFatalInIoExceptionIsFatal() {
        IOException wrapped =
                new IOException("S3 putObject failed", new FakeAwsException("Forbidden", 403));
        assertThat(RetryableClassifier.isRetryable(wrapped)).isFalse();
    }

    @Test
    void nullIsNotRetryable() {
        assertThat(RetryableClassifier.isRetryable(null)).isFalse();
    }

    /**
     * Fake AWS-shaped exception: exposes a {@code statusCode()} method like {@code S3Exception}.
     */
    private static final class FakeAwsException extends RuntimeException {
        private final int statusCode;

        FakeAwsException(String msg, int statusCode) {
            super(msg);
            this.statusCode = statusCode;
        }

        @SuppressWarnings("unused")
        public int statusCode() {
            return statusCode;
        }
    }

    /** Class name ends in {@code RetryableException} — classifier flags it as retryable. */
    private static final class SomethingRetryableException extends RuntimeException {
        SomethingRetryableException(String msg) {
            super(msg);
        }
    }
}
