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
