# Onde Witness

Proof generation service for Onde. Consumes events from external sources
and produces `.owp` proofs that any party can verify with
[Onde Verify](https://github.com/aryamind-tech/onde-verify).

## Status

Post-v1 roadmap (commercial). Reserved repository name for the Witness
service. Implementation deferred until customer validation of the
External Mode market.

If/when implementation begins, it will be pulled forward to v1 launch
(currently planned for week 6 per the strategic review).

## License

Business Source License 1.1. Converts to Apache License 2.0 on the
Change Date. See LICENSE.txt for parameters (to be added in a follow-up
commit per SPEC_DECISIONS.md D23).

## What it does

- Consumes events from external sources (Kafka, CDC, webhooks, files).
- Computes Onde-format hashes and signatures.
- Builds chain integrity for ingested events.
- Produces `.owp` proofs for ingested events.

## What it does NOT do

- Verify `.owp` files. Use [Onde Verify](https://github.com/aryamind-tech/onde-verify)
  for that.
- Replace your existing event infrastructure. Onde Witness consumes from
  it; it does not replace it.
- Modify the source systems. Onde Witness is read-only on sources.

## Architecture

Onde Witness sits as a downstream consumer of your existing event
infrastructure. It does not require modification of your source systems.
It produces `.owp` proofs that any party can verify using Onde Verify,
without requiring access to Onde Witness or any other Onde
infrastructure.

The dependency direction is one-way: **witness depends on verify, never
the other way around.** Verify holds the canonical schema and the
cryptographic primitives; witness reuses them so writers and readers
agree on the wire format byte-for-byte.

## Dependencies

- `io.onde:onde-verify` (required, for canonical schema, hash and
  signature primitives, `.owp` round-trip).
- Apache Kafka client (planned, for the Kafka source).
- Other source connector libraries as the service grows.

Server-side dependencies are explicitly allowed here. The whole point of
splitting witness from verify is that the verifier stays portable while
the witness service is free to take whatever runtime weight it needs.

## Build

`onde-witness` resolves `io.onde:onde-verify` from your local Maven
repository, so build onde-verify first:

```
cd ~/projects/onde-verify && mvn clean install
cd ~/projects/onde-witness && mvn clean verify
```

Requires JDK 21 and Maven 3.9+.

## Standalone operation

Onde Witness builds and runs without Onde Store. The Witness service
consumes from external sources (Kafka, CDC, webhooks, files) and
produces `.owp` files; it does NOT require an Onde Store deployment to
function. This is the entire point of External Mode per spec
§"Event Ingestion Model".
