# Onde Witness

Proof generation service. Consumes events from external sources and
produces verifiable `.owp` proofs that any party can verify with the
open-source [Onde Verify](https://github.com/aryamind-tech/onde-verify).

## Status

v1 launch. Commercial — BUSL 1.1 licensed.

## Distribution model

Onde Witness uses **per-adapter Docker images**. Each image bundles the
Witness server with exactly one INPUT adapter:

- `aryamind/onde-witness:0.1.0-kafka` — for Kafka event sources
- `aryamind/onde-witness:0.1.0-postgres-cdc` — Postgres CDC (post-MVP)

For MVP, only the `kafka` flavor is built and published. Other flavors
are added when those adapters become real customer work.

Why per-adapter images:

- Smaller images (no unused adapter dependencies bloat the surface).
- Cleaner dependency trees for compliance review (security teams
  approve one binary, not a multiplexer).
- Per-adapter release cadence — Kafka adapter can ship without
  forcing a Postgres CDC release.
- Independent evolution.

Customers select the right image at install time. **Adapter selection
is build-time; output destination is runtime configuration.** See
[`SPEC_DECISIONS.md`](../SPEC_DECISIONS.md) D25 + D31 for the rationale.

## Output destinations (.owp file storage)

Onde Witness writes `.owp` files to a configured destination. In
External Mode (Witness without Onde Store), these files **are** the
customer's audit-trail storage — not transport artifacts. Customers
keep them in whatever durable storage their compliance regime requires.

Available destinations:

- `filesystem` — local directory (sales demo, small deployments,
  on-prem testing). Ships in `witness-core`; no external deps.
- `s3` — AWS S3 or any S3-compatible service (MinIO, Backblaze B2,
  DigitalOcean Spaces, etc.). Ships in `witness-sink-s3`; brings the
  AWS SDK as a dependency.
- (post-MVP) `gcs`, `azure-blob`, `nfs`, `worm`.

Output destination is a **runtime configuration choice**. Every
Witness flavor (kafka, postgres-cdc, ...) bundles all production-ready
output sinks. Configuration:

```yaml
output:
  type: s3                              # or filesystem, gcs, ...
  bucket: customer-audit-trail
  prefix: onde-witness/2026/
  region: eu-west-1
  rotation:
    interval: hourly
    max_size_mb: 100
```

The same Kafka-flavor image deploys against any output destination —
customers don't need a different image for "Kafka with S3 output" vs
"Kafka with filesystem output". That distinction is runtime config.

The MVP shape of `OutputConfig` and the YAML loader land in week-6
sub-prompt 06.02b alongside the real `ProofWriter` implementations.

## Architecture

Onde Witness has four modules:

- `witness-core` — adapter-agnostic core. Defines the
  [`EventSource`](witness-core/src/main/java/io/onde/witness/core/EventSource.java)
  SPI (input), the
  [`ProofWriter`](witness-core/src/main/java/io/onde/witness/core/ProofWriter.java)
  SPI (output), the `ProofPipeline` that ties them together, and the
  default `FilesystemProofWriter` (zero external deps).
- `witness-sink-s3` — S3 output destination (AWS SDK dependency).
  Bundled into every flavor; selected at runtime when the YAML
  config carries `output.type: s3`.
- `witness-server` — deployable service. Depends on `witness-core` +
  `witness-sink-s3` + the input adapter selected by the active Maven
  profile.
- `witness-cli` — picocli wrapper for manual invocation, same per-flavor
  build model.

Input adapters live in the separate
[`onde-adapters`](https://github.com/aryamind-tech/onde-adapters)
repository. Each adapter is its own Maven module. The Witness Maven
profile selects which input adapter is included in the build.

Output destinations live in `witness-core` (filesystem) and
`witness-sink-*` modules (S3, etc.). All output sinks are bundled
into every flavor; runtime configuration selects which is active.

## What this module does

- Consumes events via the `EventSource` SPI (Kafka, Postgres CDC, ...)
- Computes Onde-format hashes and signatures (using `onde-protocol`).
- Builds chain integrity for ingested events.
- Produces `.owp` proofs (verifiable by open-source `onde-verify`).
- Writes `.owp` files to the configured destination via the
  `ProofWriter` SPI (filesystem, S3, ...).

## What this module does NOT do

- Verify `.owp` files. Use the open-source `onde-verify` library
  or CLI; verification never requires a Witness deployment.
- Replace your existing event infrastructure. Witness consumes from
  it; it does not replace it.
- Modify source systems. Witness is read-only on sources.
- Provide queryable storage of events. Use Onde Store for that.
- Handle `.owp` file retention or backup. That's the customer's
  storage practice — Witness emits files into the configured
  destination and the customer applies their existing retention,
  replication, encryption-at-rest, and access-control policies.

## Module relationships

- `onde-protocol` (Apache 2.0) — protocol/event engine, dependency.
- `onde-verify` (Apache 2.0) — verification primitives + canonical
  `.owp` proto + `OwpFileWriter` framing, dependency.
- `onde-adapters` (BUSL 1.1) — input adapter implementations,
  dependency at build time per Maven profile.

## Standalone operation

The module builds standalone with `onde-protocol`, `onde-verify`, and
`onde-adapters` available locally:

```bash
cd ~/projects/onde-protocol && mvn install
cd ~/projects/onde-verify   && mvn install
cd ~/projects/onde-adapters && mvn install
cd ~/projects/onde-witness  && mvn -P kafka clean verify
```

The Witness server does not require Onde Store at runtime — that's
the entire point of External Mode per spec v2.3 §"Event Ingestion
Model".

## SPI flavor count

The Witness server expects **exactly one** `EventSourceFactory` in
the classpath at startup, discovered via `ServiceLoader`. If zero or
multiple factories are present, the server fails fast. This is by
design: each Docker image is built for one input adapter flavor.

`ProofWriterFactory` is different: **multiple** factories CAN coexist
in the classpath (filesystem + S3 + others). The configuration's
`output.type` field selects which is instantiated at runtime. This
contrasts with input adapter selection because outputs are
runtime-configurable while inputs are build-time-fixed.

## The MVP demo

After week-6 implementation completes
(`examples/sales-demo/` filled in by sub-prompt 06.05):

```bash
cd examples/sales-demo
docker-compose up
# .owp files appear in ./output/  (filesystem output destination)
onde-verify ./output/<file>.owp
# See "VERIFIED" output
```

This demo runs against a synthetic Kafka source with filesystem
output. The same image can be reconfigured for S3 output by setting
`output.type: s3` and providing bucket credentials — no rebuild.

## Build

```bash
mvn -P kafka clean install
docker build --build-arg ADAPTER_FLAVOR=kafka \
  -t aryamind/onde-witness:0.1.0-kafka \
  -f docker/Dockerfile .
```

Requires JDK 21 and Maven 3.9+. The Docker build expects the per-flavor
JAR to be present under `witness-server/target/` (produced by the
`mvn -P kafka package` step).

## License

Business Source License 1.1. Converts to Apache License 2.0 on the
Change Date. See LICENSE.txt for parameters (deferred per
[`SPEC_DECISIONS.md`](../SPEC_DECISIONS.md) D23 + D31d).
