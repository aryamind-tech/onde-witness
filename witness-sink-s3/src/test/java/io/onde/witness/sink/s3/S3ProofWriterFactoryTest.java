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

import io.onde.witness.core.OutputConfig;
import io.onde.witness.core.ProofWriterFactory;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/**
 * Offline tests for {@link S3ProofWriterFactory#parseConfig} and the SPI registration. The actual
 * S3 write path is exercised by {@link S3ProofWriterIntegrationTest} (Docker-gated).
 */
class S3ProofWriterFactoryTest {

    private final S3ProofWriterFactory factory = new S3ProofWriterFactory();

    @Test
    void typeIdIsS3() {
        assertThat(factory.typeId()).isEqualTo("s3");
    }

    @Test
    void parseMinimalConfig() {
        OutputConfig parsed = factory.parseConfig(Map.of("bucket", "audit", "region", "eu-west-1"));
        assertThat(parsed).isInstanceOf(S3ProofWriterFactory.S3OutputConfig.class);
        var s3 = (S3ProofWriterFactory.S3OutputConfig) parsed;
        assertThat(s3.bucket()).isEqualTo("audit");
        assertThat(s3.region()).isEqualTo("eu-west-1");
        assertThat(s3.prefix()).isEmpty();
        assertThat(s3.endpointOverride()).isNull();
        assertThat(s3.accessKey()).isNull();
        assertThat(s3.secretKey()).isNull();
    }

    @Test
    void parseFullConfigWithEndpointAndCredentials() {
        Map<String, Object> raw = new HashMap<>();
        raw.put("bucket", "audit");
        raw.put("prefix", "onde-witness/2026/");
        raw.put("region", "us-east-1");
        raw.put("endpoint_override", "http://minio:9000");
        raw.put("access_key", "AKIA");
        raw.put("secret_key", "SHHH");
        var s3 = (S3ProofWriterFactory.S3OutputConfig) factory.parseConfig(raw);
        assertThat(s3.prefix()).isEqualTo("onde-witness/2026/");
        assertThat(s3.endpointOverride()).isEqualTo("http://minio:9000");
        assertThat(s3.accessKey()).isEqualTo("AKIA");
        assertThat(s3.secretKey()).isEqualTo("SHHH");
    }

    @Test
    void missingBucketIsRejected() {
        assertThatThrownBy(() -> factory.parseConfig(Map.of("region", "us-east-1")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bucket");
    }

    @Test
    void missingRegionIsRejected() {
        assertThatThrownBy(() -> factory.parseConfig(Map.of("bucket", "audit")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("region");
    }

    @Test
    void factoryDiscoverableViaServiceLoader() {
        List<ProofWriterFactory> factories =
                StreamSupport.stream(
                                ServiceLoader.load(ProofWriterFactory.class).spliterator(), false)
                        .toList();
        assertThat(factories).extracting(ProofWriterFactory::typeId).contains("s3");
    }
}
