Bundled license-verification public key (07.02 Phase 4)
========================================================

`license-public-key.pem` in this directory is the PRODUCTION Aryamind
license-issuance public key (RSA-4096, RS256). It is committed
byte-for-byte identical between onde-witness and onde-store and is
read by `LicenseVerifier` to verify customer license JWTs at node
startup and on license-rotation.

SHA-256 fingerprint:
    445ebe2e11ae2c4f148ea1c88f8fc44850c03841657e79f1c5373e57665ed27a

(Published reference will live at https://onde.io/keys/license.pub.sha256
once the marketing-site deploy of §5/§12 lands; customers can pin
against the fingerprint above in the meantime.)

The PRIVATE half of the license-issuance keypair never lives on the
operator workstation after one-time bootstrap. It exists only as:

  - `LICENSE_PRIVATE_KEY` secret on the private
    `aryamind-tech/onde-license-issuer` GitHub repo (single source of
    truth for issuance; consumed by the workflow that emits per-customer
    JWTs)
  - "Aryamind License Issuer" 1Password vault item (cold backup)

Issuance happens off-image via the operator's GitHub Actions workflow
on `aryamind-tech/onde-license-issuer` — never by the witness itself.
A local-file mode (`--private-key <path>`) remains supported in the
issuer CLI for emergency offline issuance, but is not the default
operational path.

Key rotation: regenerate the keypair, replace `LICENSE_PRIVATE_KEY` on
the issuer repo, replace this file in onde-witness + onde-store, rebuild
the Docker image, and re-issue all active licenses against the new key
before the customer image rolls out.
