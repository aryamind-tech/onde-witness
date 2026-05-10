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

import io.onde.sdk.pkcs11.Pkcs11EventSigner;
import io.onde.sdk.pkcs11.Pkcs11Exception;
import io.onde.witness.core.WitnessIdentity;
import io.onde.witness.server.WitnessServerConfig.Pkcs11Block;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/**
 * Loads a {@link WitnessIdentity} from disk.
 *
 * <p>Expected on-disk shape: a single PEM file at {@code identity.signing_key_path} containing an
 * unencrypted {@code PRIVATE KEY} (PKCS#8) for an ECDSA P-256 key. Generate with:
 *
 * <pre>
 * openssl ecparam -genkey -name prime256v1 -noout -out witness.ec.key
 * openssl pkcs8 -topk8 -nocrypt -in witness.ec.key -out witness.key
 * </pre>
 *
 * <p>For MVP the loader rejects encrypted keys — passphrase wiring is post-MVP, gated on customer
 * demand.
 *
 * <p>The public key is derived from the private key via the curve's generator point — no separate
 * {@code .pub} file is needed.
 */
public final class IdentityLoader {

    private IdentityLoader() {}

    public static WitnessIdentity load(WitnessServerConfig.IdentityConfig config) {
        if (config.usesPkcs11()) {
            return loadPkcs11(config);
        }
        Path keyFile = Paths.get(config.signingKeyPath());
        if (!Files.isRegularFile(keyFile)) {
            throw new ConfigException(
                    "identity.signing_key_path does not exist or is not a regular file: "
                            + keyFile);
        }
        String pem;
        try {
            pem = Files.readString(keyFile);
        } catch (java.io.IOException e) {
            throw new ConfigException("Failed to read signing key from " + keyFile, e);
        }
        if (pem.contains("ENCRYPTED")) {
            throw new ConfigException(
                    "encrypted PEMs are not supported in MVP — use `openssl pkcs8 -topk8 -nocrypt`"
                            + " to produce an unencrypted PKCS#8 key");
        }
        if (!pem.contains("BEGIN PRIVATE KEY")) {
            throw new ConfigException(
                    "signing key at "
                            + keyFile
                            + " is not a PKCS#8 PEM (missing 'BEGIN PRIVATE KEY' marker)");
        }
        byte[] der = pemBodyToDer(pem);
        try {
            KeyFactory kf = KeyFactory.getInstance("EC");
            PrivateKey privateKey = kf.generatePrivate(new PKCS8EncodedKeySpec(der));
            PublicKey publicKey = derivePublicFromPrivate((ECPrivateKey) privateKey, kf);
            return new WitnessIdentity(config.instanceId(), privateKey, publicKey);
        } catch (Exception e) {
            throw new ConfigException(
                    "Failed to parse signing key at " + keyFile + ": " + e.getMessage(), e);
        }
    }

    /**
     * Load a Witness identity from a PKCS#11 token (D52, prompt 09.16). Resolves the PIN from the
     * env var named in the YAML, opens (or reuses) a SunPKCS11 provider, looks up the alias, and
     * wraps the resulting JCA {@link PrivateKey} / {@link PublicKey} in a {@link WitnessIdentity}.
     *
     * <p>The Witness's downstream code (proof signing) operates on JCA {@link PrivateKey} the same
     * way regardless of whether the key lives in software or in an HSM — the produced signature
     * bytes are byte-identical (D52.1).
     */
    private static WitnessIdentity loadPkcs11(WitnessServerConfig.IdentityConfig config) {
        Pkcs11Block block = config.effectivePkcs11();
        Path lib = Paths.get(block.library());
        if (!Files.isRegularFile(lib)) {
            throw new ConfigException(
                    "identity.signing.pkcs11.library does not exist or is not a regular file: "
                            + lib);
        }
        String pin = System.getenv(block.pinEnv());
        if (pin == null || pin.isEmpty()) {
            throw new ConfigException(
                    "identity.signing.pkcs11.pin_env="
                            + block.pinEnv()
                            + " is unset or empty — populate the env var before launching the"
                            + " Witness");
        }
        char[] pinChars = pin.toCharArray();
        try {
            Pkcs11EventSigner signer =
                    Pkcs11EventSigner.forSlot(lib, block.slot(), pinChars, block.keyAlias());
            PrivateKey privateKey = signer.privateKey();
            PublicKey publicKey = signer.publicKey();
            if (publicKey == null) {
                throw new ConfigException(
                        "PKCS#11 alias '"
                                + block.keyAlias()
                                + "' on slot "
                                + block.slot()
                                + " has no associated public key — the token must store a"
                                + " certificate (created automatically by `onde key gen --pkcs11`)"
                                + " so the Witness can publish its verifying key");
            }
            return new WitnessIdentity(config.instanceId(), privateKey, publicKey);
        } catch (Pkcs11Exception e) {
            throw new ConfigException(
                    "Failed to load PKCS#11 identity for instance " + config.instanceId(), e);
        }
    }

    private static byte[] pemBodyToDer(String pem) {
        String body =
                pem.replace("-----BEGIN PRIVATE KEY-----", "")
                        .replace("-----END PRIVATE KEY-----", "")
                        .replaceAll("\\s+", "");
        return Base64.getDecoder().decode(body);
    }

    /**
     * Derive the EC public point from the private scalar by computing {@code Q = d * G} where
     * {@code G} is the curve generator. JCA exposes the curve params on the private key; we re-use
     * them so we don't have to hard-code the curve OID.
     */
    private static PublicKey derivePublicFromPrivate(ECPrivateKey privateKey, KeyFactory kf)
            throws Exception {
        ECParameterSpec params = privateKey.getParams();
        ECPoint q = scalarMultiply(privateKey.getS(), params.getGenerator(), params);
        return kf.generatePublic(new ECPublicKeySpec(q, params));
    }

    /**
     * Affine-coordinate scalar multiplication using the standard double-and-add over a short
     * Weierstrass curve {@code y^2 = x^3 + ax + b mod p}. Sufficient for v1 P-256 — production code
     * should prefer a constant-time library, but the operation here happens once at startup so the
     * side-channel surface is negligible.
     */
    private static ECPoint scalarMultiply(BigInteger k, ECPoint g, ECParameterSpec params) {
        BigInteger p = ((java.security.spec.ECFieldFp) params.getCurve().getField()).getP();
        BigInteger a = params.getCurve().getA();
        ECPoint result = ECPoint.POINT_INFINITY;
        ECPoint addend = g;
        BigInteger n = k;
        while (n.signum() > 0) {
            if (n.testBit(0)) {
                result = pointAdd(result, addend, a, p);
            }
            addend = pointAdd(addend, addend, a, p);
            n = n.shiftRight(1);
        }
        return result;
    }

    private static ECPoint pointAdd(ECPoint p1, ECPoint p2, BigInteger a, BigInteger p) {
        if (p1 == ECPoint.POINT_INFINITY) {
            return p2;
        }
        if (p2 == ECPoint.POINT_INFINITY) {
            return p1;
        }
        BigInteger x1 = p1.getAffineX();
        BigInteger y1 = p1.getAffineY();
        BigInteger x2 = p2.getAffineX();
        BigInteger y2 = p2.getAffineY();
        BigInteger lambda;
        if (x1.equals(x2)) {
            if (y1.add(y2).mod(p).signum() == 0) {
                return ECPoint.POINT_INFINITY;
            }
            // Doubling: λ = (3 x1^2 + a) / (2 y1) mod p.
            lambda =
                    x1.multiply(x1)
                            .multiply(BigInteger.valueOf(3))
                            .add(a)
                            .multiply(y1.multiply(BigInteger.TWO).modInverse(p))
                            .mod(p);
        } else {
            // Addition: λ = (y2 - y1) / (x2 - x1) mod p.
            lambda = y2.subtract(y1).multiply(x2.subtract(x1).modInverse(p)).mod(p);
        }
        BigInteger x3 = lambda.multiply(lambda).subtract(x1).subtract(x2).mod(p);
        BigInteger y3 = lambda.multiply(x1.subtract(x3)).subtract(y1).mod(p);
        return new ECPoint(x3, y3);
    }
}
