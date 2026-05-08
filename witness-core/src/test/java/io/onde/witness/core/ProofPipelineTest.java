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
package io.onde.witness.core;

import static org.assertj.core.api.Assertions.assertThat;

import io.onde.verify.OwpFile;
import io.onde.verify.OwpFileReader;
import io.onde.verify.OwpVerifier;
import io.onde.verify.VerificationReport;
import io.onde.witness.core.sink.FilesystemProofWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end pipeline tests. Each test pipes raw events through ProofPipeline → {@link
 * FilesystemProofWriter} → on-disk {@code .owp} → {@link OwpFileReader} + {@link OwpVerifier}. The
 * verifier is the open-source `onde-verify` library — any byte that the witness emits has to verify
 * under the same code an external auditor would run.
 */
class ProofPipelineTest {

    @TempDir Path tempDir;

    @Test
    void singleRotationProducesVerifiableOwp() throws Exception {
        KeyPair kp = newKeyPair();
        FilesystemProofWriter writer = new FilesystemProofWriter(tempDir);
        ProofPipeline pipeline =
                new ProofPipeline(
                        identity(kp), writer, RotationPolicy.byCount(3), "payments", upToHlc -> {});

        for (int i = 0; i < 3; i++) {
            pipeline.onEvent(rawEvent(i));
        }
        // The third onEvent should have triggered rotation by count.
        assertThat(pipeline.currentBufferSize()).isZero();

        List<Path> files = listOwpFiles(tempDir);
        assertThat(files).hasSize(1);

        VerificationReport report = verifyFile(files.get(0));
        assertThat(report.result()).isEqualTo(VerificationReport.Result.VERIFIED);
        assertThat(report.subject().getEventCount()).isEqualTo(3L);
        assertThat(report.subject().getProducerId()).isEqualTo("test-witness");
        assertThat(report.subject().getLog()).isEqualTo("payments");
    }

    @Test
    void successiveRotationsChainViaFromHashEqualsPriorToHash() throws Exception {
        KeyPair kp = newKeyPair();
        FilesystemProofWriter writer = new FilesystemProofWriter(tempDir);
        ProofPipeline pipeline =
                new ProofPipeline(
                        identity(kp), writer, RotationPolicy.byCount(2), "payments", null);

        for (int i = 0; i < 6; i++) {
            pipeline.onEvent(rawEvent(i));
        }
        // 6 events / 2 per file = 3 .owp files. listOwpFiles already sorts
        // lexically; the keys embed from-hlc-to-hlc so that ordering is
        // chronological.
        List<Path> files = listOwpFiles(tempDir);
        assertThat(files).hasSize(3);

        // Walk the chain: file N's from_hash == file N-1's to_hash.
        OwpFile prev = OwpFileReader.read(files.get(0));
        // File 0 starts at genesis (32 zero bytes).
        assertThat(prev.proof().getSubject().getFromHash().toByteArray()).isEqualTo(new byte[32]);
        for (int i = 1; i < files.size(); i++) {
            OwpFile next = OwpFileReader.read(files.get(i));
            assertThat(next.proof().getSubject().getFromHash().toByteArray())
                    .as("file %d from_hash should match file %d to_hash", i, i - 1)
                    .isEqualTo(prev.proof().getSubject().getToHash().toByteArray());
            assertThat(OwpVerifier.verify(next).result())
                    .isEqualTo(VerificationReport.Result.VERIFIED);
            prev = next;
        }
    }

    @Test
    void offsetCommitCallbackFiresAfterDurableWrite() throws Exception {
        KeyPair kp = newKeyPair();
        FilesystemProofWriter writer = new FilesystemProofWriter(tempDir);
        List<Long> commits = new ArrayList<>();
        ProofPipeline pipeline =
                new ProofPipeline(
                        identity(kp), writer, RotationPolicy.byCount(2), "payments", commits::add);

        pipeline.onEvent(rawEvent(0));
        assertThat(commits).isEmpty(); // No rotation yet.
        pipeline.onEvent(rawEvent(1));
        // Rotation triggered → callback fires once.
        assertThat(commits).hasSize(1);
        assertThat(commits.get(0)).isEqualTo(2L); // toHlc was 2 (counter starts at 1).
    }

    @Test
    void emptyRotationTimerIsNoOp() throws Exception {
        KeyPair kp = newKeyPair();
        FilesystemProofWriter writer = new FilesystemProofWriter(tempDir);
        ProofPipeline pipeline =
                new ProofPipeline(
                        identity(kp),
                        writer,
                        RotationPolicy.of(java.time.Duration.ofMillis(1), 0, 0),
                        "payments",
                        null);

        Thread.sleep(10);
        pipeline.onRotationTimer();
        assertThat(listOwpFiles(tempDir)).isEmpty();
    }

    @Test
    void closeFlushesAnyBufferedEvents() throws Exception {
        KeyPair kp = newKeyPair();
        FilesystemProofWriter writer = new FilesystemProofWriter(tempDir);
        ProofPipeline pipeline =
                new ProofPipeline(
                        identity(kp),
                        writer,
                        RotationPolicy.byCount(1000), // never rotates by count for this test
                        "payments",
                        null);

        pipeline.onEvent(rawEvent(0));
        pipeline.onEvent(rawEvent(1));
        assertThat(listOwpFiles(tempDir)).isEmpty();

        pipeline.close();
        assertThat(listOwpFiles(tempDir)).hasSize(1);
        assertThat(verifyFile(listOwpFiles(tempDir).get(0)).result())
                .isEqualTo(VerificationReport.Result.VERIFIED);
    }

    // ----- helpers -----

    private static KeyPair newKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
        return kpg.generateKeyPair();
    }

    private static WitnessIdentity identity(KeyPair kp) {
        return new WitnessIdentity("test-witness", kp.getPrivate(), kp.getPublic());
    }

    private static RawEvent rawEvent(int seed) {
        Map<String, byte[]> headers = new HashMap<>();
        headers.put("trace_id", ("trace-" + seed).getBytes());
        return new RawEvent(
                "test",
                "test:0:" + seed,
                System.currentTimeMillis() + seed,
                ("k" + seed).getBytes(),
                ("payload-" + seed).getBytes(),
                headers);
    }

    private static List<Path> listOwpFiles(Path dir) throws IOException {
        try (var s = Files.walk(dir)) {
            return s.filter(p -> p.toString().endsWith(".owp")).sorted().toList();
        }
    }

    private static VerificationReport verifyFile(Path owp) throws Exception {
        return OwpVerifier.verify(OwpFileReader.read(owp));
    }
}
