/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.sink.s3;

import io.onde.witness.core.OutputConfig;
import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.ProofWriterFactory;
import java.net.URI;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/**
 * SPI factory for S3 output. Registered via {@code
 * META-INF/services/io.onde.witness.core.ProofWriterFactory}; selected at runtime when the YAML
 * config carries {@code output.type: s3}.
 *
 * <p>Real config-shape parsing lands in week-6 sub-prompt 06.02b. For MVP the factory expects the
 * config object to expose accessors via the placeholder {@link S3OutputConfig} interface — adapters
 * that do not implement that interface receive a hard error pointing at the YAML field that needs
 * to be set.
 */
public final class S3ProofWriterFactory implements ProofWriterFactory {

    public static final String TYPE = "s3";

    @Override
    public String typeId() {
        return TYPE;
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
        return new S3ProofWriter(builder.build(), s3.bucket(), s3.prefix());
    }

    /**
     * Minimal accessors the factory needs from the config. Real shape (rotation policy, multipart
     * threshold, credentials provider, etc.) lands in 06.02b.
     */
    public interface S3OutputConfig extends OutputConfig {

        String bucket();

        String prefix();

        String region();

        /**
         * Optional endpoint URL — when set, points the S3 client at a non-AWS S3-compatible service
         * (MinIO, Backblaze B2, DigitalOcean Spaces). Empty or {@code null} for native AWS S3.
         */
        String endpointOverride();
    }
}
