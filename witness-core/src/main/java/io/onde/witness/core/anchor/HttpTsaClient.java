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
package io.onde.witness.core.anchor;

import io.onde.witness.core.anchor.TimeAnchoringConfig.TsaEndpoint;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.security.SecureRandom;

/**
 * JDK-only HTTP client implementing the {@link TsaClient} SPI for RFC 3161 trusted-timestamp
 * authorities (D50.3, prompt 09.14).
 *
 * <p>Builds the {@code TimeStampReq} bytes manually (DER) so the witness-core module avoids a hard
 * Bouncy Castle dependency — production deployments use this client to talk to DigiCert / FreeTSA /
 * customer TSAs, and the heavy parsing of the response token happens in {@code onde-verify}'s
 * {@code Rfc3161AnchorVerifier}.
 *
 * <p>The TSA POST is a standard HTTP exchange:
 *
 * <pre>
 * POST {endpoint.url}                Content-Type: application/timestamp-query
 *                                     Body: DER-encoded TimeStampReq
 * 200 OK                              Content-Type: application/timestamp-reply
 *                                     Body: DER-encoded TimeStampResp
 * </pre>
 *
 * <p>The response contains a {@code TimeStampToken} (CMS SignedData) that the verifier can parse.
 * This client extracts the {@code timeStampToken} field per RFC 3161 §3.4 — it is the SECOND
 * element of the outer SEQUENCE in the response, after the {@code PKIStatusInfo}.
 *
 * <p>Out of scope for v0.1.0: client cert auth, OCSP stapling, retry logic. A failed TSA request
 * surfaces as {@link TsaClient.TsaClientException} so the {@link TimeAnchorScheduler} can log and
 * skip to the next configured endpoint per D50.3.
 */
public final class HttpTsaClient implements TsaClient {

    private static final byte[] SHA256_OID =
            new byte[] {0x06, 0x09, 0x60, (byte) 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x02, 0x01};

    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final SecureRandom rng;

    public HttpTsaClient() {
        this(10_000, 15_000);
    }

    public HttpTsaClient(int connectTimeoutMs, int readTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.rng = new SecureRandom();
    }

    @Override
    public byte[] requestToken(TsaEndpoint endpoint, byte[] sha256ChainHead)
            throws TsaClientException {
        if (sha256ChainHead == null || sha256ChainHead.length != 32) {
            throw new TsaClientException(
                    "sha256ChainHead must be 32 bytes; got "
                            + (sha256ChainHead == null ? -1 : sha256ChainHead.length));
        }
        try {
            byte[] requestBody = buildTimeStampReq(sha256ChainHead);
            byte[] responseBody = post(endpoint, requestBody);
            return extractTimeStampToken(responseBody);
        } catch (IOException e) {
            throw new TsaClientException(
                    "TSA request to " + endpoint.url() + " failed: " + e.getMessage(), e);
        }
    }

    private byte[] post(TsaEndpoint endpoint, byte[] body) throws IOException {
        URL url = URI.create(endpoint.url()).toURL();
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/timestamp-query");
        conn.setRequestProperty("Accept", "application/timestamp-reply");
        conn.setConnectTimeout(connectTimeoutMs);
        conn.setReadTimeout(readTimeoutMs);
        conn.setDoOutput(true);
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body);
        }
        int code = conn.getResponseCode();
        if (code / 100 != 2) {
            throw new IOException("TSA returned HTTP " + code);
        }
        try (InputStream in = conn.getInputStream();
                ByteArrayOutputStream sink = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) {
                sink.write(buf, 0, n);
            }
            return sink.toByteArray();
        }
    }

    /**
     * Build a minimal RFC 3161 {@code TimeStampReq} for a SHA-256 digest. The structure is:
     *
     * <pre>
     * TimeStampReq ::= SEQUENCE {
     *   version       INTEGER  { v1(1) },
     *   messageImprint MessageImprint,
     *   reqPolicy     OBJECT IDENTIFIER  OPTIONAL,
     *   nonce         INTEGER  OPTIONAL,
     *   certReq       BOOLEAN  DEFAULT FALSE
     * }
     * MessageImprint ::= SEQUENCE {
     *   hashAlgorithm AlgorithmIdentifier,
     *   hashedMessage OCTET STRING
     * }
     * </pre>
     */
    private byte[] buildTimeStampReq(byte[] sha256Digest) {
        // AlgorithmIdentifier (SHA-256) — SEQUENCE { OID, NULL? we skip params for SHA-256 }.
        byte[] hashAlg = derSequence(SHA256_OID);
        // hashedMessage — OCTET STRING wrapping the digest.
        byte[] hashedMessage = derOctetString(sha256Digest);
        // MessageImprint
        byte[] messageImprint = derSequence(concat(hashAlg, hashedMessage));
        // version v1 = INTEGER 1
        byte[] version = new byte[] {0x02, 0x01, 0x01};
        // nonce — INTEGER, random non-zero 64-bit
        byte[] nonceBytes = new byte[8];
        rng.nextBytes(nonceBytes);
        nonceBytes[0] &= 0x7F; // keep nonce non-negative for the BigInteger encoding
        if (nonceBytes[0] == 0) nonceBytes[0] = 0x01;
        byte[] nonce = derInteger(new BigInteger(1, nonceBytes));
        // certReq TRUE — ask the TSA to include its signing cert in the response.
        byte[] certReq = new byte[] {0x01, 0x01, (byte) 0xFF};
        return derSequence(concat(version, messageImprint, nonce, certReq));
    }

    /**
     * Parse the outer SEQUENCE of the TSA response and return the {@code timeStampToken} bytes
     * (DER-encoded {@code ContentInfo}). Per RFC 3161 §3.4, the response is:
     *
     * <pre>
     * TimeStampResp ::= SEQUENCE {
     *   status         PKIStatusInfo,
     *   timeStampToken TimeStampToken OPTIONAL
     * }
     * </pre>
     */
    private byte[] extractTimeStampToken(byte[] responseBody) throws IOException {
        DerCursor cursor = new DerCursor(responseBody);
        cursor.expectSequence();
        // Skip PKIStatusInfo (SEQUENCE).
        cursor.skipElement();
        if (cursor.eof()) {
            throw new IOException("TSA response missing timeStampToken");
        }
        return cursor.takeElement();
    }

    // ---------------- minimal DER helpers ----------------

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] p : parts) total += p.length;
        byte[] out = new byte[total];
        int pos = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }

    private static byte[] derSequence(byte[] contents) {
        return derTagged(0x30, contents);
    }

    private static byte[] derOctetString(byte[] contents) {
        return derTagged(0x04, contents);
    }

    private static byte[] derInteger(BigInteger value) {
        byte[] mag = value.toByteArray();
        return derTagged(0x02, mag);
    }

    private static byte[] derTagged(int tag, byte[] contents) {
        byte[] lenBytes = derLength(contents.length);
        byte[] out = new byte[1 + lenBytes.length + contents.length];
        out[0] = (byte) tag;
        System.arraycopy(lenBytes, 0, out, 1, lenBytes.length);
        System.arraycopy(contents, 0, out, 1 + lenBytes.length, contents.length);
        return out;
    }

    private static byte[] derLength(int len) {
        if (len < 0x80) return new byte[] {(byte) len};
        if (len < 0x100) return new byte[] {(byte) 0x81, (byte) len};
        if (len < 0x10000) return new byte[] {(byte) 0x82, (byte) (len >>> 8), (byte) len};
        if (len < 0x1000000) {
            return new byte[] {(byte) 0x83, (byte) (len >>> 16), (byte) (len >>> 8), (byte) len};
        }
        return new byte[] {
            (byte) 0x84, (byte) (len >>> 24), (byte) (len >>> 16), (byte) (len >>> 8), (byte) len
        };
    }

    /** Tiny stateful DER reader used to peel the outer SEQUENCE off the TSA response. */
    private static final class DerCursor {
        private final byte[] data;
        private int pos;
        private int end;

        DerCursor(byte[] data) {
            this.data = data;
            this.pos = 0;
            this.end = data.length;
        }

        boolean eof() {
            return pos >= end;
        }

        void expectSequence() throws IOException {
            int tag = readByte();
            if (tag != 0x30) {
                throw new IOException(
                        "expected SEQUENCE tag 0x30, got " + Integer.toHexString(tag));
            }
            int len = readLength();
            if (pos + len > data.length) {
                throw new IOException("SEQUENCE extends past response body");
            }
            // Constrain the cursor to the SEQUENCE's contents.
            this.end = pos + len;
        }

        void skipElement() throws IOException {
            int tag = readByte();
            int len = readLength();
            if (pos + len > end) {
                throw new IOException("element extends past parent SEQUENCE");
            }
            pos += len;
            // Avoid unused-variable warnings.
            if (tag == 0) throw new IOException("unexpected tag 0");
        }

        byte[] takeElement() throws IOException {
            int tagPos = pos;
            int tag = readByte();
            int len = readLength();
            int contentEnd = pos + len;
            if (contentEnd > end) {
                throw new IOException("element extends past parent SEQUENCE");
            }
            byte[] out = new byte[contentEnd - tagPos];
            System.arraycopy(data, tagPos, out, 0, out.length);
            pos = contentEnd;
            // Avoid unused-variable warnings.
            if (tag == 0) throw new IOException("unexpected tag 0");
            return out;
        }

        private int readByte() throws IOException {
            if (pos >= data.length) throw new IOException("unexpected end of DER stream");
            return data[pos++] & 0xFF;
        }

        private int readLength() throws IOException {
            int first = readByte();
            if ((first & 0x80) == 0) return first;
            int n = first & 0x7F;
            if (n == 0 || n > 4) {
                throw new IOException("unsupported DER length encoding: " + n + " octets");
            }
            int len = 0;
            for (int i = 0; i < n; i++) {
                len = (len << 8) | readByte();
            }
            return len;
        }
    }
}
