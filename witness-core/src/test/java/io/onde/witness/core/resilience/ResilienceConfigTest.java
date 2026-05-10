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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.onde.witness.core.resilience.ResilienceConfig.RetryPolicy;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link ResilienceConfig}. */
class ResilienceConfigTest {

    @Test
    void defaultsAreSensible() {
        ResilienceConfig defaults = ResilienceConfig.defaults();
        assertThat(defaults.kafkaPoll().maxAttempts()).isEqualTo(10);
        assertThat(defaults.s3Write().maxAttempts()).isEqualTo(5);
        assertThat(defaults.kafkaPoll().attemptTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(defaults.s3Write().attemptTimeout()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void rejectsZeroOrNegativeMaxAttempts() {
        assertThatThrownBy(
                        () ->
                                new RetryPolicy(
                                        0,
                                        Duration.ofMillis(10),
                                        Duration.ofMillis(20),
                                        Duration.ofSeconds(1),
                                        2.0d))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsConstantBackoff() {
        // multiplier < 1.0 — anti-pattern (thundering herd). Reject at construction.
        assertThatThrownBy(
                        () ->
                                new RetryPolicy(
                                        3,
                                        Duration.ofMillis(10),
                                        Duration.ofMillis(20),
                                        Duration.ofSeconds(1),
                                        0.5d))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMaxBelowInitial() {
        assertThatThrownBy(
                        () ->
                                new RetryPolicy(
                                        3,
                                        Duration.ofMillis(50),
                                        Duration.ofMillis(10),
                                        Duration.ofSeconds(1),
                                        2.0d))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsZeroAttemptTimeout() {
        assertThatThrownBy(
                        () ->
                                new RetryPolicy(
                                        3,
                                        Duration.ofMillis(10),
                                        Duration.ofMillis(20),
                                        Duration.ZERO,
                                        2.0d))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullSubBlocksFillFromDefaults() {
        ResilienceConfig partial = new ResilienceConfig(null, null);
        assertThat(partial.kafkaPoll()).isEqualTo(ResilienceConfig.defaultKafkaPoll());
        assertThat(partial.s3Write()).isEqualTo(ResilienceConfig.defaultS3Write());
    }
}
