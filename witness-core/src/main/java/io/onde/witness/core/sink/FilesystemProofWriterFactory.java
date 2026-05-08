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
package io.onde.witness.core.sink;

import io.onde.witness.core.OutputConfig;
import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.ProofWriterFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Objects;

/**
 * SPI factory for the default filesystem output. Registered via {@code
 * META-INF/services/io.onde.witness.core.ProofWriterFactory}; selected at runtime when the YAML
 * config carries {@code output.type: filesystem}.
 */
public final class FilesystemProofWriterFactory implements ProofWriterFactory {

    public static final String TYPE = "filesystem";

    @Override
    public String typeId() {
        return TYPE;
    }

    @Override
    public OutputConfig parseConfig(Map<String, Object> raw) {
        Objects.requireNonNull(raw, "raw");
        Object path = raw.get("path");
        if (!(path instanceof String pathString) || pathString.isBlank()) {
            throw new IllegalArgumentException(
                    "filesystem output requires a non-empty 'path' field; got " + path);
        }
        return new FilesystemOutputConfig(pathString);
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

    /** Strongly-typed view of the {@code output:} block when {@code type: filesystem}. */
    public record FilesystemOutputConfig(String path) implements OutputConfig {
        @Override
        public String type() {
            return TYPE;
        }
    }
}
