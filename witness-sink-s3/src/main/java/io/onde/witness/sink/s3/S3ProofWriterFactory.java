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

import io.onde.witness.core.OutputConfig;
import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.ProofWriterFactory;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/**
 * SPI factory for S3 output. Registered via {@code
 * META-INF/services/io.onde.witness.core.ProofWriterFactory}; selected at runtime when the YAML
 * config carries {@code output.type: s3}.
 *
 * <p>Configuration accepts an optional {@code endpoint_override} field for S3-compatible services
 * (MinIO, Backblaze B2, DigitalOcean Spaces, etc.) and optional explicit credentials. When
 * credentials are absent, the AWS SDK default credential chain is used (env vars, IAM role, etc.).
 */
public final class S3ProofWriterFactory implements ProofWriterFactory {

    public static final String TYPE = "s3";

    @Override
    public String typeId() {
        return TYPE;
    }

    @Override
    public OutputConfig parseConfig(Map<String, Object> raw) {
        Objects.requireNonNull(raw, "raw");
        String bucket = requireString(raw, "bucket");
        String region = requireString(raw, "region");
        String prefix = (String) raw.getOrDefault("prefix", "");
        String endpointOverride = (String) raw.get("endpoint_override");
        String accessKey = (String) raw.get("access_key");
        String secretKey = (String) raw.get("secret_key");
        return new S3OutputConfig(bucket, prefix, region, endpointOverride, accessKey, secretKey);
    }

    @Override
    public ProofWriter create(OutputConfig config) {
        if (!(config instanceof S3OutputConfig s3)) {
            throw new IllegalArgumentException(
                    "s3 output requires S3OutputConfig, got "
                            + (config == null ? "null" : config.getClass().getName()));
        }
        S3ClientBuilder builder = S3Client.builder().region(Region.of(s3.region()));
        if (s3.endpointOverride() != null && !s3.endpointOverride().isEmpty()) {
            builder = builder.endpointOverride(URI.create(s3.endpointOverride()));
        }
        if (s3.accessKey() != null && s3.secretKey() != null) {
            builder =
                    builder.credentialsProvider(
                            StaticCredentialsProvider.create(
                                    AwsBasicCredentials.create(s3.accessKey(), s3.secretKey())));
        }
        return new S3ProofWriter(builder.build(), s3.bucket(), s3.prefix());
    }

    private static String requireString(Map<String, Object> raw, String key) {
        Object v = raw.get(key);
        if (!(v instanceof String s) || s.isBlank()) {
            throw new IllegalArgumentException(
                    "s3 output requires a non-empty '" + key + "' field; got " + v);
        }
        return s;
    }

    /** Strongly-typed view of the {@code output:} block when {@code type: s3}. */
    public record S3OutputConfig(
            String bucket,
            String prefix,
            String region,
            String endpointOverride,
            String accessKey,
            String secretKey)
            implements OutputConfig {
        @Override
        public String type() {
            return TYPE;
        }
    }
}
