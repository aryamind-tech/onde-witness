# Witness image access — customer onboarding procedure

Status: prompt 07.02 Phase 3
Audience: Aryamind sales + delivery engineering
Customer-facing target: ready-to-deploy in **under 30 minutes** from the
moment the commercial license is signed.

This document describes how a paying customer receives the Onde Witness
Docker image and the license key needed to start it. Witness is **not
distributed publicly** (no Docker Hub, no Maven Central — see
`STRATEGY_DECISIONS.md`); every customer is provisioned via one of the
two channels below.

---

## Six-step procedure

### Step 1 — Sales confirms commercial license is signed and pilot has started

Pre-conditions:
- Counter-signed commercial license PDF stored in the Aryamind sales vault.
- Pilot kick-off call completed; success criteria written down.
- Internal `CRM/onboarding` issue opened with the customer record.

Aryamind owner: Sales / account manager.

### Step 2 — Customer provides delivery details

Sales collects from the customer:

1. Technical contact email (will receive license key + delivery URL).
2. Preferred delivery channel (A or B — see below).
3. **For Channel A:** customer technical contact's GitHub username.
4. **For Channel B:** PGP public key (optional but recommended for
   encrypted email of the pre-signed URL).
5. Initial deployment scale: expected Kafka topic count + monthly event
   volume bracket (used to set the license claims).

Aryamind owner: Sales (customer-facing) hands off to Delivery engineering.

### Step 3 — Aryamind issues a license key

Delivery engineering runs the off-image `aryamind-license-issuer` tool
against the secret-manager-held license-issuance private key:

```text
license-issuer issue \
    --customer-id <opaque-id-from-CRM> \
    --tier <starter|growth|enterprise> \
    --topics <licensed-topic-cap> \
    --events-per-month <licensed-monthly-cap> \
    --expires-at <YYYY-MM-DDTHH:MM:SSZ>
```

Output: a compact RS256-signed JWT. Stored in the customer record;
never logged to a shared channel.

The Witness verifies this JWT at startup against the bundled public
key (`witness-server/src/main/resources/license/license-public-key.pem`,
replaced at production-image-build time — see `EXECUTION_NOTES.md` for
the operator manual action).

Aryamind owner: Delivery engineering.

### Step 4 — Channel A or Channel B delivery

#### Channel A — Private container registry access

For customers comfortable with registry-based deployments.

1. Delivery engineering adds the customer's GitHub user as a
   Collaborator on the `onde-witness` package in the `aryamind-tech`
   org (packages-default-private is enabled). Scope: read:packages,
   restricted to the licensed version line (e.g. `0.1.x`).
2. Customer accepts the collaborator invite and authenticates to GHCR
   with a personal access token they generate (`read:packages` scope).
3. Customer pulls:

   ```bash
   docker pull ghcr.io/aryamind-tech/onde-witness:0.1.0-kafka
   ```

4. Customer verifies the image signature via cosign keyless mode
   (no key file needed — Sigstore/Fulcio certificate identity proves
   the image was built by the Aryamind `build-witness.yml` workflow
   at a specific git ref). The exact `cosign verify-blob` recipe ships
   in `cosign-status.txt` inside the build workflow's run artifacts.

#### Channel B — Signed tar archive (air-gapped path)

For customers in air-gapped or registry-restricted environments.

1. Delivery engineering retrieves the build artifacts from the
   `Build Witness (private)` workflow run (image tarball
   `onde-witness-0.1.0-kafka.tar`, SHA-256 manifest, cosign signature,
   CycloneDX SBOM).
2. The tarball is GPG-signed with the Aryamind release key (operator
   manual action — see `EXECUTION_NOTES.md` Phase 6 / GPG block):

   ```bash
   gpg --armor --detach-sign \
       --output onde-witness-0.1.0-kafka.tar.asc \
       onde-witness-0.1.0-kafka.tar
   ```

3. Delivery engineering uploads the bundle to the Aryamind release S3
   bucket and generates a 30-day pre-signed URL (operator manual action —
   bucket provisioning is documented in `EXECUTION_NOTES.md`).
4. The pre-signed URL is sent to the customer's technical contact via
   PGP-encrypted email (when the customer supplied a PGP public key in
   Step 2) or via the contracted secure transfer channel otherwise.
5. Customer downloads, verifies, and loads:

   ```bash
   gpg --verify onde-witness-0.1.0-kafka.tar.asc onde-witness-0.1.0-kafka.tar
   sha256sum -c onde-witness-0.1.0-kafka.tar.sha256
   docker load -i onde-witness-0.1.0-kafka.tar
   ```

### Step 5 — Customer confirms successful pull/load and license validation

Customer runs the witness with their license key:

```bash
docker run --rm \
    -e WITNESS_LICENSE_KEY="<the-jwt-issued-in-step-3>" \
    -v /etc/onde:/etc/onde:ro \
    onde-witness:0.1.0-kafka /etc/onde/witness.yaml
```

Equivalent CLI flag form:

```bash
docker run --rm onde-witness:0.1.0-kafka \
    --license-key=<the-jwt> /etc/onde/witness.yaml
```

Expected log line on success (info level):

```text
License verified: customer=<id>, tier=<tier>, expires_at=<instant>
```

Failure modes (fail-fast on startup, exit code 2):

| Scenario | Operator-facing message contains |
|---|---|
| No key supplied | `--license-key`, `WITNESS_LICENSE_KEY`, `support@onde.io` |
| Key expired | `expired at <instant>`, `support@onde.io` |
| Bad signature | `signature did not match`, `support@onde.io` |

The customer reports the success log line back to the Delivery
engineering owner.

### Step 6 — Pilot is operationally ready

Delivery engineering closes the `CRM/onboarding` issue with:
- Channel used (A or B)
- License key fingerprint (first 8 hex chars of SHA-256)
- Wall-clock duration from license signed → `License verified` log line
- Any deviation notes for the next iteration of this playbook

The 30-minute target time covers Steps 3–5; Step 1 is sales-driven and
Step 2 depends on customer responsiveness. When the customer
pre-supplies the Step 2 data during the pilot kick-off call, the
30-minute clock is reliably hit.

---

## Renewal procedure (forward reference)

License renewal re-runs Steps 3 and 5 only — the channel access from
Step 4 stays in place across renewals. The renewed JWT replaces the
prior `WITNESS_LICENSE_KEY` value and the witness is restarted. Manual
revocation (when needed) follows the support process; runtime
revocation infrastructure is post-MVP per the prompt 07.02 Out-of-scope
list.
