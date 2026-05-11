Bundled license-verification public key (07.02 Phase 4)
========================================================

`license-public-key.pem` in this directory is a PLACEHOLDER 2048-bit RSA
public key, generated for the source tree only. It MUST be replaced
before any production / customer image build.

Operator manual action — replace before release build:

    1. Retrieve the production Aryamind license-issuance public key from
       the Aryamind secret manager (1Password vault: "Onde Release Keys";
       item: "license-issuance / public").
    2. Overwrite this file (`witness-server/src/main/resources/license/
       license-public-key.pem`) with the production PEM.
    3. Confirm the SHA-256 of the replaced file matches the published
       fingerprint at https://onde.io/keys/license.pub.sha256 (one-time
       publishing step described in EXECUTION_NOTES.md).
    4. Re-build the Docker image (`mvn -P kafka -DskipTests package` +
       `docker build`).

The PRIVATE half of the license-issuance keypair never leaves the
Aryamind secret manager. Issuance signing happens off-image via the
internal `aryamind-license-issuer` tool — never by the witness itself.
