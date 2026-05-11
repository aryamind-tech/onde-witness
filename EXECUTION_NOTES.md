# Execution notes

This file aggregates the per-prompt execution context for onde-witness.
Latest prompt at the top.

---

## Prompt 10.06 — K8s integration test plan (ARTIFACTS only)

Date: 2026-05-09
Tier plan reference: "10.06 — Kubernetes integration test plan".

### Scope as executed

Customer-facing K8s integration test plan, manifests, sample expected
output, and a kind-based CI workflow. **No actual cluster runs were
performed** — Rancher Desktop install / cluster apply / kind CI trigger
are operator manual actions. Per the artifacts-only scope all
deliverables are static text.

### Deliverables

| Deliverable | Path |
|-------------|------|
| Test plan README | `docs/test-plans/k8s-rancher/README.md` (480 lines) |
| Manifests (9 files) | `docs/test-plans/k8s-rancher/manifests/*.yaml` |
| Expected-output fixtures (4 files) | `docs/test-plans/k8s-rancher/expected-output/*.txt` |
| CI workflow | `.github/workflows/k8s-integration.yml` |

### Manifest-set deviation

The prompt asked for 8 manifests; we shipped 9 (an extra
`40-producer-slow-job.yaml`) because Scenario C's restart-resilience
test needs a slow-rate producer that's distinct from Scenario A's
burst producer — keeping them in separate Job manifests lets a
customer apply them independently and re-run scenarios without
re-templating. The README's manifest-set table calls this out.

### Operator manual actions (must be performed before first CI run)

1. **Generate a long-lived (12-month) "CI test pilot" license JWT**
   against the Aryamind license-issuance private key, using the
   off-image issuer tool from `docs/customer-onboarding/image-access.md`
   Step 3.
2. **Bind `WITNESS_LICENSE_JWT_CI` as a repository secret** in
   GitHub Settings -> Secrets and Variables -> Actions.
3. **Bind `LATEST_BUILD_RUN_ID`** to the most recent green
   `build-witness.yml` run ID. The integration workflow downloads the
   witness image tarball artifact via the GitHub Artifacts API; this
   secret needs to be refreshed on every successful production build
   (mechanise with a separate workflow when cadence justifies it;
   manual for v0.1.0).
4. **Trigger the workflow once manually** via `workflow_dispatch` to
   confirm the kind cluster spins up and Scenarios A-D pass before
   relying on the nightly schedule.

### Pragmatic choices

1. **Bitnami Kafka chart over Strimzi.** Strimzi's operator-CR pattern
   is production-grade but adds 2-3 minutes of operator boot and
   ~250 MiB extra RAM. For a laptop demo the Bitnami chart's single
   StatefulSet pod is faster to Ready and easier for a customer ops
   engineer to debug.
2. **Single-broker KRaft mode** in `10-kafka-values.yaml`. KRaft
   removes the ZooKeeper dependency (one fewer pod, ~250 MiB less
   RAM). Production deployments use 3+ brokers across nodes.
3. **`Recreate` strategy on the Witness Deployment.** The single
   ReadWriteOnce PVC would deadlock under RollingUpdate (new pod can't
   attach until the old releases). `Recreate` is correct for the
   single-replica MVP.
4. **Demo signing key in the ConfigMap.** Mounted at `0400` via
   `defaultMode`. Documented in-file as DEMO ONLY — production mounts
   from a Secret (or PKCS#11 / external KMS per `docs/pkcs11-setup.md`).
5. **Verify Job re-runnable by `delete + apply`.** `ttlSecondsAfterFinished:
   600` cleans up Completed/Failed Jobs after 10 minutes for repeated
   experimentation without manual cleanup.
6. **Synthetic-but-realistic expected output.** Timestamps, instance
   IDs, and tamper-attribution byte offsets are chosen to match the
   manifests in this directory. Customer runs will differ in
   timestamps but match the structure (counts, pass/fail markers,
   tamper-attribution block shape).
7. **CI uses kind, not Rancher Desktop.** Rancher Desktop is desktop
   software not designed for CI. The customer-facing plan still
   targets Rancher Desktop because that's what customer ops teams use.
8. **Workflow fetches witness image as a tarball artifact** (not a
   GHCR pull). Avoids needing a long-lived registry PAT in CI; the
   `GITHUB_TOKEN` already has access to the same-repo Artifacts API.

### Skipped / out-of-scope

- Actual Rancher Desktop install + cluster apply (operator manual).
- Actual kind CI run (workflow YAML written but not triggered; secrets
  not bound in this prompt).
- Actual production license JWT issuance (operator manual; placeholder
  in `31-witness-license-secret.yaml` is intentionally invalid so
  Scenario D's negative test passes without operator intervention).

### Validation

`python3 -c "yaml.safe_load_all"` parses cleanly on all 9 manifests
and the workflow. No actual `kubectl apply --dry-run=server` validation
because that requires a live cluster — operator manual.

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
