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

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link MicrometerWitnessMetrics}. */
class MicrometerWitnessMetricsTest {

    @Test
    void incrementsRegisterAndAccumulate() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MicrometerWitnessMetrics metrics = new MicrometerWitnessMetrics(registry);

        metrics.increment("onde_witness_s3_write_retries_total");
        metrics.increment("onde_witness_s3_write_retries_total");
        metrics.increment("onde_witness_s3_write_failures_total");

        assertThat(registry.counter("onde_witness_s3_write_retries_total").count()).isEqualTo(2.0d);
        assertThat(registry.counter("onde_witness_s3_write_failures_total").count())
                .isEqualTo(1.0d);
    }

    @Test
    void noopMetricsDropEverything() {
        WitnessMetrics noop = WitnessMetrics.noop();
        noop.increment("onde_witness_kafka_poll_retries_total");
        // No assertion needed — exercise the code path. Smoke-test the contract: never throws.
    }
}
