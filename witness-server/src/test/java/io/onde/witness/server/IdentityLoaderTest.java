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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.onde.witness.core.WitnessIdentity;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IdentityLoaderTest {

    @TempDir Path tempDir;

    @Test
    void roundTripsAFreshlyGeneratedP256Key() throws Exception {
        KeyPair kp = freshP256();
        Path pem = writePkcs8Pem(kp.getPrivate().getEncoded());

        WitnessIdentity loaded =
                IdentityLoader.load(
                        new WitnessServerConfig.IdentityConfig("prod-witness-01", pem.toString()));

        assertThat(loaded.instanceId()).isEqualTo("prod-witness-01");
        // The derived public key bytes must match the keypair generator's
        // public key bytes — that's the whole point of deriving Q = d * G.
        ECPublicKey loadedPub = (ECPublicKey) loaded.verifyingKey();
        ECPublicKey originalPub = (ECPublicKey) kp.getPublic();
        assertThat(loadedPub.getW().getAffineX()).isEqualTo(originalPub.getW().getAffineX());
        assertThat(loadedPub.getW().getAffineY()).isEqualTo(originalPub.getW().getAffineY());

        // End-to-end: signing with the loaded private key must verify under
        // the loaded public key.
        byte[] msg = "hello-onde".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(loaded.signingKey());
        signer.update(msg);
        byte[] sig = signer.sign();

        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(loaded.verifyingKey());
        verifier.update(msg);
        assertThat(verifier.verify(sig)).isTrue();
    }

    @Test
    void rejectsEncryptedPem() throws Exception {
        Path pem = tempDir.resolve("enc.key");
        Files.writeString(
                pem,
                """
                -----BEGIN ENCRYPTED PRIVATE KEY-----
                MIIBpDA+BgkqhkiG9w0BBQ0wMTAZBgkqhkiG9w0BBQwwDAQI...
                -----END ENCRYPTED PRIVATE KEY-----
                """);

        assertThatThrownBy(
                        () ->
                                IdentityLoader.load(
                                        new WitnessServerConfig.IdentityConfig(
                                                "w1", pem.toString())))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("encrypted");
    }

    @Test
    void rejectsNonPemBlob() throws Exception {
        Path pem = tempDir.resolve("garbage.key");
        Files.writeString(pem, "not a pem at all\nrandom bytes\n");

        assertThatThrownBy(
                        () ->
                                IdentityLoader.load(
                                        new WitnessServerConfig.IdentityConfig(
                                                "w1", pem.toString())))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("BEGIN PRIVATE KEY");
    }

    @Test
    void rejectsMissingFile() {
        Path missing = tempDir.resolve("does-not-exist.key");
        assertThatThrownBy(
                        () ->
                                IdentityLoader.load(
                                        new WitnessServerConfig.IdentityConfig(
                                                "w1", missing.toString())))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("does not exist");
    }

    // ---- D52 / 09.16: PKCS#11 wiring tests ----------------------------------------------------

    @Test
    void pkcs11RejectsMissingLibrary() {
        WitnessServerConfig.Pkcs11Block block =
                new WitnessServerConfig.Pkcs11Block(
                        "/this/path/does/not/exist/libpkcs11.so", 0, "HSM_PIN_TEST", "alias");
        WitnessServerConfig.SigningConfig signing =
                new WitnessServerConfig.SigningConfig("pkcs11", block);
        WitnessServerConfig.IdentityConfig cfg =
                new WitnessServerConfig.IdentityConfig("w-hsm", null, signing);

        assertThatThrownBy(() -> IdentityLoader.load(cfg))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("does not exist");
    }

    @Test
    void pkcs11RejectsUnsetPinEnvVar() {
        // Use a temp file path that exists so we get past the library-existence check.
        Path realFile = tempDir.resolve("fake-lib.so");
        try {
            Files.writeString(realFile, "not a real lib");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        WitnessServerConfig.Pkcs11Block block =
                new WitnessServerConfig.Pkcs11Block(
                        realFile.toString(),
                        0,
                        "ONDE_TEST_DEFINITELY_UNSET_PIN_ENV_" + System.nanoTime(),
                        "alias");
        WitnessServerConfig.SigningConfig signing =
                new WitnessServerConfig.SigningConfig("pkcs11", block);
        WitnessServerConfig.IdentityConfig cfg =
                new WitnessServerConfig.IdentityConfig("w-hsm", null, signing);

        assertThatThrownBy(() -> IdentityLoader.load(cfg))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("pin_env");
    }

    @Test
    void rejectsCorruptedDerBody() throws Exception {
        // Valid PEM markers, garbage base64 body — the EC KeyFactory should reject it.
        Path pem = tempDir.resolve("corrupt.key");
        Files.writeString(
                pem,
                "-----BEGIN PRIVATE KEY-----\n"
                        + Base64.getEncoder().encodeToString(new byte[] {1, 2, 3, 4})
                        + "\n-----END PRIVATE KEY-----\n");

        assertThatThrownBy(
                        () ->
                                IdentityLoader.load(
                                        new WitnessServerConfig.IdentityConfig(
                                                "w1", pem.toString())))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("Failed to parse signing key");
    }

    private static KeyPair freshP256() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
        return kpg.generateKeyPair();
    }

    private Path writePkcs8Pem(byte[] der) throws Exception {
        Path file = tempDir.resolve("witness.key");
        String base64 = Base64.getEncoder().encodeToString(der);
        StringBuilder pem = new StringBuilder();
        pem.append("-----BEGIN PRIVATE KEY-----\n");
        for (int i = 0; i < base64.length(); i += 64) {
            pem.append(base64, i, Math.min(i + 64, base64.length())).append('\n');
        }
        pem.append("-----END PRIVATE KEY-----\n");
        Files.writeString(file, pem.toString(), StandardCharsets.UTF_8);
        return file;
    }
}
