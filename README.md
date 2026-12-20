> ⚠️ **DECOMMISSIONED 2026-05-15.** Onde was retired as a product line; its
> architectural ideas and byte-identity cross-implementation harness were
> carried forward into [CarveTrace](https://github.com/aryamind-tech/carvetrace).
> This repo is preserved read-only for git-archaeology. No new work.

# Onde Witness

Generate cryptographically defensible, tamper-evident proofs from your Kafka streams. Drop
Witness next to your existing event infrastructure; it produces `.owp` proof files anyone
can verify with the open-source [Onde Verify](https://github.com/aryamind-tech/onde-verify)
— no trust in Aryamind required.

When something goes wrong — a disputed transaction, a regulator request, a litigation hold,
an insurance claim — Witness gives you a forensic-grade artefact that proves what your event
records actually said at the time, byte for byte.

## Try the 60-second demo

```bash
git clone https://github.com/aryamind-tech/onde-witness.git
cd onde-witness/examples/sales-demo
docker compose up
```

The included Kafka cluster, synthetic producer, and Witness instance run in containers; `.owp`
files appear in `./output/` within seconds. Run `./validate-demo.sh` afterwards to see the
open-source verifier confirm them. Full walkthrough:
[`examples/sales-demo/README.md`](examples/sales-demo/README.md).

## What this is

Onde Witness is a proof-generation service. It reads events from your existing Kafka cluster
(or other event sources, post-MVP) and produces verifiable `.owp` files. Your event
infrastructure stays unchanged — Witness sits next to it.

The output `.owp` files are:

- **Cryptographically signed** with the Witness instance's ECDSA P-256 key — anyone with the
  public key can confirm the proof's authenticity
- **Hash-chained** — file-to-file continuity prevents silent tampering or reordering across
  rotations
- **Self-contained** — `.owp` carries every byte needed for verification (header, schema
  references, signatures, Merkle proofs), no external lookup required
- **Verifiable forever** — the open-source `onde-verify` CLI works regardless of whether
  Aryamind is still in business

Witness is the entry product of the Onde commercial layer. If you want a native verifiable
event store with stronger guarantees rather than augmenting an existing system, see
[Onde Store](https://github.com/aryamind-tech/onde-store).

## Distribution model — per-adapter images

Onde Witness uses **per-adapter container images**. Each image bundles the Witness server
with exactly one INPUT adapter:

- Kafka flavour — the only adapter shipped at MVP
- Postgres CDC, S3 polling, webhooks — post-MVP, customer-driven

Per-adapter rather than multi-adapter because:

- Smaller images — no unused adapter dependencies bloat the surface
- Cleaner dependency trees for compliance review
- Per-adapter release cadence — Kafka adapter can ship without forcing Postgres CDC
- Independent evolution

**Adapter selection is build-time; output destination is runtime configuration.** See
[`SPEC_DECISIONS.md`](https://github.com/aryamind-tech/onde/blob/main/SPEC_DECISIONS.md)
D25 + D31 for the rationale.

Per [`STRATEGY_DECISIONS.md`](https://github.com/aryamind-tech/onde/blob/main/STRATEGY_DECISIONS.md):
**no public Docker Hub** for any Onde commercial module. Customer images are delivered via
private container registry (or signed `docker save` tarballs) once a pilot agreement is in
place. The local sales demo above builds its image from source — no public pull required.

## Output destinations

Onde Witness writes `.owp` files to a configured destination, runtime-selected via
`output.type` in the YAML config:

- `filesystem` — local directory (sales demo, small deployments, on-prem testing). Ships in
  `witness-core`; no external dependencies.
- `s3` — AWS S3 or any S3-compatible service (MinIO, Backblaze B2, DigitalOcean Spaces,
  etc.). Ships in `witness-sink-s3`.
- (post-MVP) `gcs`, `azure-blob`, `nfs`, `worm`-locked variants.

The same Kafka-flavour image deploys against any output destination — customers don't need a
different image for "Kafka with S3 output" vs "Kafka with filesystem output". That distinction
is runtime config.

## Status

- **Version**: `0.1.0-SNAPSHOT` (commercial layer ships post-validation-gate per
  [`STRATEGY_DECISIONS.md`](https://github.com/aryamind-tech/onde/blob/main/STRATEGY_DECISIONS.md))
- **License**: Proprietary commercial. Source available to paying customers under NDA.
- **Distribution**: private direct delivery (no Docker Hub, no Maven Central).
- **Input adapters**: Kafka. Postgres CDC, S3, webhooks — post-MVP, customer-driven.
- **Output destinations**: filesystem, S3.

## Configuration

Operators deploying Witness should read [`docs/configuration.md`](docs/configuration.md) — a
complete reference for every YAML field accepted by the Witness server, with three runnable
example configs (local dev / production EU / sales demo).

### External time anchoring is default-enabled

Per F-17 closure (D50.7-D50.12), Witness enables external RFC 3161 time anchoring by default
on first start, using bundled FreeTSA + DigiCert TSAs as defaults. On startup operators see
a stderr notice:

```
[onde-witness] External time anchoring ENABLED with bundled defaults (FreeTSA, DigiCert).
[onde-witness] PRODUCTION DEPLOYMENTS: configure your contracted TSA via
[onde-witness]   timeAnchoring.tsaUrl in witness.yaml before going live.
```

This default ensures every `.owp` produced is anchored to an independent TSA from the moment
Witness starts. Production customers MUST configure their contracted TSA via
`timeAnchoring.tsaUrl` before going live — the bundled defaults are best-effort placeholders,
not service-level commitments. See `timeAnchoring.*` in
[`docs/configuration.md`](docs/configuration.md) and the TSA-selection guidance in
the operations playbook §10.4.

## Pilots

Pilot pricing and scope are €15-30K for a 1-week, 1-Kafka-topic engagement that delivers
working `.owp` proofs verifiable by your auditor. Conversion to multi-year is typically
€30-100K/year. Contact `pilots@aryamind.ma` to start a discovery conversation.

## License

Proprietary commercial license — see LICENSE.txt (under finalisation per prompt 09.03).
Distribution to paying customers via signed direct delivery; the public GitHub repo exists
for SCM linkage from the commercial license agreement, not for self-service download.

---

## For module maintainers

### Build

```bash
mvn -P kafka clean package
```

The `kafka` Maven profile bakes the Kafka EventSource adapter
([`adapters-kafka-bridge`](https://github.com/aryamind-tech/onde-adapters)) into the Witness
server jar. Flavour profiles for other adapters land post-MVP. Requires JDK 21 + Maven 3.9+,
plus a local install of the prerequisites in dependency order:

```bash
( cd ../onde-protocol         && mvn -DskipTests install )
( cd ../onde-verify           && mvn -DskipTests install )
( cd ../onde-sdk-java         && mvn -DskipTests install )   # publishes onde-sdk-java-core
( cd ../onde-store            && mvn -DskipTests install )
( cd ../onde-adapters/adapters-kafka-bridge && mvn -DskipTests install )
( cd .                        && mvn -P kafka package )
```

The Docker build expects the per-flavour JAR to be present under `witness-server/target/`
(produced by the `mvn -P kafka package` step).

### Architecture

Onde Witness has four modules:

- **`witness-core`** — adapter-agnostic core. Defines the `EventSource` SPI (input) and the
  `ProofWriter` SPI (output), the `ProofPipeline` that ties them together, the `WitnessIdentity`
  + `EventChainBuilder` + `RotationPolicy` types, and the default `FilesystemProofWriter`.
- **`witness-sink-s3`** — S3 output destination (AWS SDK dependency). Bundled into every
  flavour; selected at runtime when YAML carries `output.type: s3`.
- **`witness-server`** — deployable service. `WitnessConfigLoader` parses YAML; `IdentityLoader`
  loads the signing key; `SpiResolver` finds the correct factories via Java `ServiceLoader`;
  `WitnessServerApplication` ties everything together with a graceful-shutdown SIGTERM hook.
- **`witness-cli`** — picocli wrapper for manual invocation, same per-flavour build model.

Input adapters live in the separate
[`onde-adapters`](https://github.com/aryamind-tech/onde-adapters) repo (Kafka source today).
Each adapter is its own Maven module. The Witness Maven profile selects which input adapter
is included in the build.

### SPI discovery rules

The Witness server expects **exactly one** `EventSourceFactory` on the classpath at startup
(discovered via `ServiceLoader`). Zero or multiple factories cause fail-fast; this matches the
"per-adapter image" build model.

`ProofWriterFactory` is different: **multiple** factories may coexist (filesystem + S3 + …).
The configuration's `output.type` selects which is instantiated at runtime — outputs are
runtime-configurable while inputs are build-time-fixed.

### Module dependencies

- Depends on `ma.aryamind.onde:onde-protocol` and `ma.aryamind.onde:onde-verify` (Apache 2.0)
  for canonical event types and the `.owp` Protobuf schema
- Depends on `ma.aryamind.onde:onde-sdk-java-core` (Apache 2.0) for `EventSigner` (used to
  sign generated `.owp` files)
- Adapter modules implement the `EventSource` SPI declared in `witness-core` and are
  discovered via Java `ServiceLoader` at startup

### Internal references

- `SPEC_DECISIONS.md` D25, D31 — Option B distribution model (one Witness flavour per adapter)
- `docs/onde_technical_spec_v2.3.docx` §T31 (proof file format) + §T32 (component stack)
