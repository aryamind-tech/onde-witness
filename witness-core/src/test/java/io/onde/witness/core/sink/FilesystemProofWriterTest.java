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

import static org.assertj.core.api.Assertions.assertThat;

import io.onde.witness.core.OutputConfig;
import io.onde.witness.core.ProofWriter;
import io.onde.witness.core.ProofWriterFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Unit tests for {@link FilesystemProofWriter} and its SPI registration. */
class FilesystemProofWriterTest {

    @TempDir Path tempDir;

    @Test
    void writesPayloadAndPersistsBytes() throws Exception {
        FilesystemProofWriter writer = new FilesystemProofWriter(tempDir);
        byte[] payload = "hello-onde".getBytes();
        writer.write("simple.owp", payload);

        Path target = tempDir.resolve("simple.owp");
        assertThat(Files.exists(target)).isTrue();
        assertThat(Files.readAllBytes(target)).isEqualTo(payload);
    }

    @Test
    void createsIntermediateSubdirectories() throws Exception {
        FilesystemProofWriter writer = new FilesystemProofWriter(tempDir);
        writer.write("witness/2026/05/03/proof.owp", "x".getBytes());

        assertThat(Files.exists(tempDir.resolve("witness/2026/05/03/proof.owp"))).isTrue();
    }

    @Test
    void leavesNoTempFileBehindOnSuccess() throws Exception {
        FilesystemProofWriter writer = new FilesystemProofWriter(tempDir);
        writer.write("a/b.owp", "y".getBytes());

        try (var s = Files.walk(tempDir)) {
            List<Path> tempFiles = s.filter(p -> p.toString().contains(".tmp.")).toList();
            assertThat(tempFiles).isEmpty();
        }
    }

    @Test
    void overwriteSameKeyReplacesContent() throws Exception {
        FilesystemProofWriter writer = new FilesystemProofWriter(tempDir);
        writer.write("k.owp", "v1".getBytes());
        writer.write("k.owp", "v2".getBytes());

        assertThat(Files.readAllBytes(tempDir.resolve("k.owp"))).isEqualTo("v2".getBytes());
    }

    @Test
    void factoryDiscoverableViaServiceLoader() {
        List<ProofWriterFactory> factories =
                StreamSupport.stream(
                                ServiceLoader.load(ProofWriterFactory.class).spliterator(), false)
                        .toList();
        assertThat(factories).extracting(ProofWriterFactory::typeId).contains("filesystem");
    }

    @Test
    void factoryParseConfigRejectsMissingPath() {
        FilesystemProofWriterFactory factory = new FilesystemProofWriterFactory();
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> factory.parseConfig(Map.of()));
    }

    @Test
    void factoryRoundTripFromMapToWriter() throws Exception {
        FilesystemProofWriterFactory factory = new FilesystemProofWriterFactory();
        Map<String, Object> raw = new HashMap<>();
        raw.put("path", tempDir.toString());
        OutputConfig parsed = factory.parseConfig(raw);
        assertThat(parsed.type()).isEqualTo("filesystem");
        try (ProofWriter writer = factory.create(parsed)) {
            writer.write("from-factory.owp", "bytes".getBytes());
        }
        assertThat(Files.readAllBytes(tempDir.resolve("from-factory.owp")))
                .isEqualTo("bytes".getBytes());
    }
}
