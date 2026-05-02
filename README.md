# Onde Witness

Proof generation service for Onde. Consumes events from external sources
and produces `.owp` proofs that any party can verify with
[Onde Verify](https://github.com/aryamind-tech/onde-verify).

## Status

Roadmap (post-v1). Apache 2.0 licensed.

This module is roadmap (post-v1) pending customer validation. The v1
launch focuses on Onde Store (full producer-owned event store) and Onde
Verify (standalone verification library). Onde Witness will ship when
customer demand validates the External Mode use case.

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

## License

Apache 2.0 — see [LICENSE](LICENSE).
