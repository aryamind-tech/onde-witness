# Execution notes

This file aggregates the per-prompt execution context for onde-witness.
Latest prompt at the top.

---

## Prompt 07.02 — Witness private direct delivery (CODE/DOCS only)

Date: 2026-05-09
Tier plan reference: "07.02 — Witness private direct delivery".

### Scope as executed

Code, configuration, workflow YAML, and documentation only. All
operator-driven infrastructure work (S3 bucket setup, GHCR private
org / per-customer team provisioning, real GPG key generation,
production license signing) is **deferred to operator manual actions**
listed below. The placeholder license-verification public key bundled
in `witness-server/src/main/resources/license/license-public-key.pem`
is a freshly-generated 2048-bit RSA key used solely so the source tree
parses; it MUST be replaced before any production image build.

### Phases delivered

| Phase | Scope | Status |
|-------|-------|--------|
| 1 — Private build pipeline | `.github/workflows/build-witness.yml` | Done |
| 2 — Customer delivery infra | Documented as operator manual actions | **Skipped (manual)** |
| 3 — Onboarding procedure | `docs/customer-onboarding/image-access.md` | Done |
| 4 — License-key infrastructure | `LicenseKey`, `LicenseVerifier`, wired to `WitnessServerApplication` | Done |
| 5 — Telemetry (opt-in) | `TelemetryReporter`, `TelemetrySnapshot`, YAML stanza, default-disabled | Done |
| 6 — S3 release artifact storage | Documented as operator manual action | **Skipped (manual)** |

### Operator manual actions (must be performed before production cutover)

These are intentionally NOT scripted in code or workflow YAML. They
require a human with the right secrets-manager / cloud-console / GitHub
org access:

1. **Replace the placeholder license-verification public key.**
   - Source path: `witness-server/src/main/resources/license/license-public-key.pem`
   - Production key location: 1Password vault "Onde Release Keys",
     item "license-issuance / public" (TBD; create at first issuance).
   - Verification: re-build the image; `cosign verify` should still pass.
2. **Generate the Aryamind license-issuance keypair (RSA 2048).**
   - Private key stays in 1Password / Aryamind secret manager. Never
     committed, never in CI.
   - Public key copied to (1) above.
   - Drives the off-image `aryamind-license-issuer` tool that signs
     per-customer JWTs (build of that tool is a separate prompt).
3. **Generate the Aryamind release GPG key (Channel B archive signing).**
   - Stored in 1Password "Onde Release Keys", item "release / gpg".
   - Public block published at `https://onde.io/keys/release.gpg`.
   - Used to sign the `onde-witness-<ver>.tar` archive before pre-signed-
     URL distribution.
4. **Generate the Aryamind cosign keypair (image-signing).**
   - Bind `COSIGN_PRIVATE_KEY` and `COSIGN_PASSWORD` as repository
     secrets in `aryamind-tech/onde-witness` Settings → Secrets.
   - Public key published at `https://onde.io/keys/cosign.pub`.
5. **Provision the Aryamind release S3 bucket.**
   - Bucket: `s3://aryamind-onde-releases/` (or per ops convention).
   - Object layout: `releases/witness/<version>-<flavor>/...`
   - Server-side encryption (SSE-KMS), versioning enabled, access
     restricted to Aryamind delivery role + pre-signed URL generation.
   - Retention: indefinite (audit-clause requirement).
6. **Provision the private GHCR org and per-customer team.**
   - Org: `aryamind-private` (rename to operator preference).
   - Per-customer team: `customer-<opaque-id>` with read-only on
     `onde-witness` package, restricted to the licensed version line.
   - Bind `GHCR_PAT` as a repository secret if the workflow's
     `push_to_ghcr` flag is to be flipped on.
7. **Stand up the telemetry endpoint.**
   - Default URL: `https://telemetry.aryamind.ma/v1/witness`.
   - Accepts JSON POST with the `TelemetrySnapshot` shape (see
     `witness-server/src/main/java/io/onde/witness/server/telemetry/TelemetrySnapshot.java`).
   - Until the endpoint exists the telemetry path is wire-tested but
     never invoked outbound (default-disabled).

### Files added / modified

- Added: `.github/workflows/build-witness.yml`
- Added: `docs/customer-onboarding/image-access.md`
- Added: `witness-server/src/main/java/io/onde/witness/server/license/LicenseKey.java`
- Added: `witness-server/src/main/java/io/onde/witness/server/license/LicenseVerifier.java`
- Added: `witness-server/src/main/java/io/onde/witness/server/license/LicenseVerificationException.java`
- Added: `witness-server/src/main/java/io/onde/witness/server/telemetry/TelemetrySnapshot.java`
- Added: `witness-server/src/main/java/io/onde/witness/server/telemetry/TelemetryReporter.java`
- Added: `witness-server/src/main/resources/license/license-public-key.pem` (placeholder)
- Added: `witness-server/src/main/resources/license/README.txt`
- Added: `witness-server/src/test/java/io/onde/witness/server/license/LicenseVerifierTest.java`
- Added: `witness-server/src/test/java/io/onde/witness/server/telemetry/TelemetryReporterTest.java`
- Modified: `pom.xml` — `nimbus-jose-jwt` 9.41.2 in `<dependencyManagement>`.
- Modified: `witness-server/pom.xml` — `nimbus-jose-jwt` runtime + `mockito-core` test scope.
- Modified: `witness-server/src/main/java/io/onde/witness/server/WitnessServerConfig.java` —
  `telemetry:` YAML stanza; `effectiveTelemetry()`.
- Modified: `witness-server/src/main/java/io/onde/witness/server/WitnessServerApplication.java` —
  `--license-key=<value>` flag, `WITNESS_LICENSE_KEY` env var, fail-fast license verification,
  telemetry-reporter wiring + log lines.
- Modified: `EXECUTION_NOTES.md` — this section.

### Test counts

- Baseline (`mvn -P kafka verify`): 81 tests run, 1 skipped.
- After 07.02: 86 tests run, 1 skipped. Net +5 tests:
  - `LicenseVerifierTest` — valid JWT, expired JWT, missing key (3).
  - `TelemetryReporterTest` — disabled-by-default no-call, enabled wire path (2).

`mvn -P kafka verify` passes (spotless + checkstyle gates ok).

### Pragmatic choices

1. **`nimbus-jose-jwt` over `auth0/java-jwt`**: smaller transitive
   surface and the `RSASSAVerifier` API takes a plain `RSAPublicKey`
   — no JWK plumbing for the v0.1.0 single-issuer setup.
2. **License verification runs before YAML config load.** Rationale:
   the license is a gate on starting at all; we want the fail-fast path
   to short-circuit before opening files / sockets / mounting volumes.
3. **Telemetry reporter wired but no outbound call from `main`.** The
   prompt asks for the wire path; the actual cadence (hourly heartbeat,
   etc.) is post-MVP scheduling. v0.1.0 lands the constructor + the
   `report()` surface so a follow-up scheduler in 09.05.x can drop in
   without touching the verifier.
4. **Telemetry payload is a hand-rolled JSON string.** Avoids pulling
   Jackson into a path that already only carries a 5-field object;
   keeps the surface scrutable for the audit-clause backstop.
5. **Per-customer GHCR team name in the workflow is a placeholder
   (`aryamind-private`).** The org name is encoded in the optional push
   step but the actual provisioning is operator manual action #6.

---

# Execution notes — prompt 09.05 (Resilience hardening, Witness-narrowed)

Date: 2026-05-09
Tier plan reference: "09.05 — Resilience hardening, Witness-narrowed (30-60 min)".

## Scope narrowing

This execution covered only the witness-side of prompt 09.05. The original prompt also targets
the SDK gRPC client; that work is **explicitly deferred** to v0.1.1 / a future prompt. Rationale:

- The witness is the Tier-A production target with the biggest blast-radius from a transient
  Kafka or S3 outage; resilience there pays for itself immediately.
- The SDK `OndeClient` already exists in `onde-sdk-java` (a separate repository). Touching two
  repos in one tight tier slot would have made the change-set too large to review safely.
- The cross-impl conformance gate that the WASM verifier and the Python verifier share has no
  bearing on SDK resilience — the wire format is unchanged, so deferring the SDK work does not
  block the v0.1.0 launch wave.

Scope summary:

| Phase | Scope | Status |
|-------|-------|--------|
| 1 — Inventory | Witness rows only | Done (D54 in SPEC_DECISIONS) |
| 2 — SDK gRPC wrapping | n/a (deferred) | **Skipped** — see follow-up below |
| 3 — Witness Kafka consumer resilience | Witness-side decorator (`ResilientEventSource`) | Done |
| 4 — Witness S3 writer resilience | `ResilientProofWriter` decorator | Done |
| 5 — Configuration exposure | YAML `resilience:` block + `WitnessServerConfig.toResilienceConfig` | Done |
| 6 — Metrics | Micrometer-backed counters via `WitnessMetrics` SPI | Done |
| 7 — Tests | JUnit + Mockito; no Testcontainers / no LocalStack | Done |
| 8 — Commit / spec patch / findings | D54 added; spec bumped to v3.1.2; verify-python findings updated | Done |

## Follow-up: SDK gRPC resilience (out of scope here)

The `onde-sdk-java` repository's `OndeClient` still ships without a Resilience4j wrapper around
its gRPC calls to the Store. The full prompt 09.05 §2 deliverable (retry + circuit breaker +
timeout on the SDK client, with builder-level customer overrides) lands in a future prompt
**09.05.1 — SDK resilience hardening** scheduled for v0.1.1. Acceptance criteria carry over:

- `RetryConfig` rejects `INVALID_ARGUMENT`, `NOT_FOUND`, `PERMISSION_DENIED`,
  `UNAUTHENTICATED`, `FAILED_PRECONDITION`.
- `CircuitBreakerConfig` opens at >= 50% failure rate over a 20-call sliding window.
- `TimeLimiterConfig` defaults to 10 s.
- `OndeClient.builder()` exposes overrides for all three.
- `onde_sdk_grpc_*` Prometheus metrics emitted.

A finding entry in `onde-verify-python/findings.md` (F-13) carries the same context for the
cross-impl conformance reviewer.

## Pragmatic choices documented for the audit (09.07)

1. **Counter names follow the `s3_write` prefix even when the underlying writer is filesystem.**
   Intent: operators read the prefix as "proof writer" rather than "S3 specifically", and the
   metric still makes sense in a filesystem-only deployment. Alternative considered: route by
   sink-type via a tag. Rejected for v0.1.0 — the Micrometer registry is wired with no tags by
   default; a labelled counter would add operational surface area without buying anything for
   the witness flow today.
2. **Circuit breaker NOT wired** for the Kafka poll path. The Kafka client carries its own
   retry / backoff for transient broker errors; layering a CircuitBreaker on top would mask
   the Kafka-side semantics and surface fail-fast errors that the upstream consumer-group
   protocol would otherwise have absorbed. Native-Mode gRPC-to-Store (post-MVP for the witness
   sink) is the right place for a CircuitBreaker; that integration follows the SDK work in
   v0.1.1.
3. **`runWithTimeout` uses a daemon `ExecutorService`** rather than the
   `resilience4j-timelimiter` module. Reason: `TimeLimiter` requires a `ScheduledExecutorService`
   plumbed through the witness lifecycle, and the per-write decoration adds enough complexity
   that the simpler `Future.get(timeout)` is equivalent for the synchronous write path.
4. **`RetryableClassifier` reflectively reads `statusCode()`** so witness-core does not depend
   on the AWS SDK at compile time. The S3 module's `S3Exception` is detected via the reflected
   `statusCode()` accessor; the heuristic also short-circuits to retryable for known network
   exception types (`SocketException`, `InterruptedIOException`, `TimeoutException`,
   `ClosedChannelException`).
5. **Default backoff multiplier 2.0**: matches industry convention (AWS SDK, Resilience4j docs)
   and prevents thundering-herd retries on shared-outage events.

## Test counts

- Baseline `mvn test`: 57 tests run (1 skipped).
- After 09.05: 90 tests run (1 skipped). Net +33 tests across `witness-core`,
  `witness-sink-s3`, and `witness-server`.

`mvn verify` passes (spotless + checkstyle gates ok).
