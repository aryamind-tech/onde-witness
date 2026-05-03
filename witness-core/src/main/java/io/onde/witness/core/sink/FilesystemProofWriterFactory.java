/*
 * Copyright (c) 2026 The Onde Authors.
 * Licensed under the Business Source License 1.1.
 */
package io.onde.witness.core.sink;

import io.onde.witness.core.OutputConfig;
import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.ProofWriterFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * SPI factory for the default filesystem output. Registered via {@code
 * META-INF/services/io.onde.witness.core.ProofWriterFactory}; selected at runtime when the YAML
 * config carries {@code output.type: filesystem}.
 *
 * <p>Real config-shape parsing lands in week-6 sub-prompt 06.02b. For MVP the factory expects the
 * config object to expose a {@code path()} accessor via the placeholder {@link
 * FilesystemOutputConfig} interface — adapters that do not implement that interface receive a hard
 * error pointing at the YAML field that needs to be set.
 */
public final class FilesystemProofWriterFactory implements ProofWriterFactory {

    public static final String TYPE = "filesystem";

    @Override
    public String typeId() {
        return TYPE;
    }

    @Override
    public ProofWriter create(OutputConfig config) {
        if (!(config instanceof FilesystemOutputConfig fs)) {
            throw new IllegalArgumentException(
                    "filesystem output requires FilesystemOutputConfig, got "
                            + (config == null ? "null" : config.getClass().getName()));
        }
        Path outputDir = Paths.get(fs.path());
        try {
            return new FilesystemProofWriter(outputDir);
        } catch (IOException e) {
            throw new UncheckedIOException(
                    "could not initialise filesystem output at " + outputDir, e);
        }
    }

    /**
     * Minimal accessor the factory needs from the config. Real shape (rotation policy, max size,
     * etc.) lands in 06.02b.
     */
    public interface FilesystemOutputConfig extends OutputConfig {

        String path();
    }
}
