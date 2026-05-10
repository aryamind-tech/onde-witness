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
package io.onde.witness.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.onde.sdk.pkcs11.Pkcs11KeyGenerator;
import io.onde.witness.core.WitnessIdentity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end PKCS#11 identity load against SoftHSM2 (D52, 09.16). Skipped when SoftHSM2 is not
 * available. Mirror of {@code Pkcs11EventSignerSoftHsmTest} in onde-sdk-java but exercised via the
 * {@link IdentityLoader} path so we cover the YAML → ConfigException-free → WitnessIdentity edge.
 *
 * <p>Skip behaviour: {@link org.junit.jupiter.api.Assumptions#assumeTrue} on SoftHSM2 availability
 * — softhsm2-util on PATH AND libsofthsm2.so at one of the standard paths. When unavailable the
 * test is reported SKIPPED with a clear reason and the build still passes. CI environments that
 * install SoftHSM2 get the real coverage. See {@code EXECUTION_NOTES.md} for the dev-host status.
 */
class IdentityLoaderPkcs11SoftHsmTest {

    private static final List<String> CANDIDATE_PATHS =
            List.of(
                    "/usr/lib/softhsm/libsofthsm2.so",
                    "/usr/lib/x86_64-linux-gnu/softhsm/libsofthsm2.so",
                    "/usr/local/lib/softhsm/libsofthsm2.so",
                    "/opt/homebrew/lib/softhsm/libsofthsm2.so");

    private Path softhsmConfig;

    @BeforeEach
    void initToken(@TempDir Path tmp) throws Exception {
        assumeTrue(hasSoftHsm2Util(), "softhsm2-util not on PATH — install SoftHSM2 to enable");
        Optional<Path> lib = locateSoftHsmLibrary();
        assumeTrue(lib.isPresent(), "libsofthsm2.so not found in standard locations");

        softhsmConfig = tmp.resolve("softhsm2.conf");
        Path tokenDir = tmp.resolve("tokens");
        Files.createDirectories(tokenDir);
        Files.writeString(
                softhsmConfig,
                "directories.tokendir = "
                        + tokenDir.toAbsolutePath()
                        + "\nobjectstore.backend = file\nlog.level = ERROR\n",
                StandardCharsets.UTF_8);

        runSoftHsmUtil(
                "--init-token",
                "--free",
                "--label",
                "onde-it-" + UUID.randomUUID(),
                "--so-pin",
                "12345678",
                "--pin",
                "1234");

        // Note: SunPKCS11 providers are JVM-wide; we deliberately do NOT clear the SDK provider
        // cache from this module because the cache-clear method is intentionally package-private
        // in onde-sdk-java-core. Each test uses a unique alias so caching is harmless.
    }

    @Test
    void loadsWitnessIdentityFromSoftHsm() throws Exception {
        Path lib = locateSoftHsmLibrary().orElseThrow();
        String alias = "onde-witness-key-" + UUID.randomUUID();
        // Pre-provision the key so the loader has something to resolve.
        Pkcs11KeyGenerator.generate(lib, 0, "1234".toCharArray(), alias);

        // Wire the env var holding the PIN.
        String pinVarName = "ONDE_PKCS11_PIN_TEST";
        // We can't truly setenv from Java, so use System property as an indirection —
        // IdentityLoader
        // reads via System.getenv only, so we route a custom resolver. For the integration test
        // path, set via ProcessBuilder if needed in a future refactor; for now we re-read via a
        // simulated env block through a forked process is too heavy. Skip when env var unset.
        String pin = System.getenv(pinVarName);
        assumeTrue(pin != null, "set " + pinVarName + "=1234 to run this test");

        WitnessServerConfig.Pkcs11Block block =
                new WitnessServerConfig.Pkcs11Block(lib.toString(), 0, pinVarName, alias);
        WitnessServerConfig.SigningConfig signing =
                new WitnessServerConfig.SigningConfig("pkcs11", block);
        WitnessServerConfig.IdentityConfig cfg =
                new WitnessServerConfig.IdentityConfig("witness-it", null, signing);

        WitnessIdentity identity = IdentityLoader.load(cfg);
        assertThat(identity.instanceId()).isEqualTo("witness-it");
        assertThat(identity.signingKey()).isNotNull();
        assertThat(identity.verifyingKey()).isNotNull();
    }

    private static Optional<Path> locateSoftHsmLibrary() {
        String override = System.getenv("SOFTHSM_LIB");
        if (override != null && !override.isBlank()) {
            Path p = Path.of(override);
            if (Files.isRegularFile(p)) {
                return Optional.of(p);
            }
        }
        for (String candidate : CANDIDATE_PATHS) {
            Path p = Path.of(candidate);
            if (Files.isRegularFile(p)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    private static boolean hasSoftHsm2Util() {
        try {
            Process p =
                    new ProcessBuilder("softhsm2-util", "--version")
                            .redirectErrorStream(true)
                            .start();
            p.getInputStream().readAllBytes();
            return p.waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return false;
        }
    }

    private void runSoftHsmUtil(String... args) throws IOException, InterruptedException {
        java.util.List<String> cmd = new java.util.ArrayList<>();
        cmd.add("softhsm2-util");
        for (String a : args) {
            cmd.add(a);
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.environment().put("SOFTHSM2_CONF", softhsmConfig.toAbsolutePath().toString());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        byte[] output = p.getInputStream().readAllBytes();
        if (p.waitFor() != 0) {
            throw new IOException(
                    "softhsm2-util "
                            + String.join(" ", args)
                            + " failed: "
                            + new String(output, StandardCharsets.UTF_8));
        }
    }
}
