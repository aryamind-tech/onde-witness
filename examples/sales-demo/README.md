# Onde Witness — 60-Second Demo

This is what Onde Witness does, end to end:

> **Take events from your Kafka. Produce cryptographically verifiable
> `.owp` proof files. Anyone — including your auditor — can verify them
> without trusting Onde.**

You don't need to install anything beyond Docker.

## Run it

```bash
docker compose up
```

Wait about 60 seconds. You'll see:

1. Kafka starts.
2. Onde Witness starts and subscribes to the `payments` topic.
3. A synthetic producer publishes 100 sample payment events.
4. Witness consumes the events, signs them, chains them, and writes
   `.owp` files to `./output/`.

When you see Witness log `wrote .owp file`, you're done. Stop the
stack with `Ctrl-C` (or `docker compose down`).

```bash
$ ls output/payments/
demo-witness/2026/05/03/from-1-to-25.owp
demo-witness/2026/05/03/from-26-to-50.owp
demo-witness/2026/05/03/from-51-to-75.owp
demo-witness/2026/05/03/from-76-to-100.owp
```

Each file holds 25 events (rotation: `max_event_count: 25`). Adjacent
files chain — file N's `from_hash` equals file N-1's `to_hash`, so a
verifier can detect any missing or reordered file.

## Verify a `.owp` file

`.owp` files are verifiable by anyone with the open-source
[`onde-verify`](https://github.com/aryamind-tech/onde-verify) CLI.
The verifier is Apache 2.0 — your audit trail outlives the vendor.

Download the verifier (one-time):

```bash
curl -L -o onde-verify.jar \
  https://github.com/aryamind-tech/onde-verify/releases/download/v0.1.0/onde-verify-cli.jar
```

Verify any file:

```bash
java -jar onde-verify.jar output/payments/demo-witness/2026/05/03/from-1-to-25.owp
```

Expected output:

```
Onde Proof Verification
========================
File: from-1-to-25.owp
Producer: demo-witness
Events: 25

Signature ........... PASS
Chain integrity ..... PASS (25 events)
Merkle inclusion .... PASS

Result: VERIFIED
```

Verify all four files at once:

```bash
./verify-script.sh
```

## Try corrupting a file

Tampering must be detectable; otherwise the proof is worth nothing.
Flip a single byte and re-verify:

```bash
FILE=$(find output -name '*.owp' | head -1)
dd if=/dev/urandom of="$FILE" bs=1 count=1 seek=200 conv=notrunc
java -jar onde-verify.jar "$FILE"
```

Expected:

```
Chain integrity ..... FAIL
  Event N: parent_hash mismatch

Result: VERIFICATION FAILED
```

Re-running the demo from scratch (`rm -rf output/* && docker compose
up`) restores untampered files.

## What just happened

Onde Witness:

1. **Consumed events from your Kafka** without altering Kafka in any
   way. Witness is purely a downstream consumer; you keep your existing
   pipeline untouched.
2. **Produced signed, chained, verifiable proof files**. Every event is
   covered by a Merkle proof; every file links to the previous one.
3. **Allowed independent verification** with no Onde infrastructure.
   The verifier is open source and stays open source.

This is the **Proof Augmentation Deployment** model: Onde sits next to
your existing stack, not in front of it.

## Verify in a browser

Don't want to install anything? Drop a `.owp` file onto
[verify.onde.io](https://verify.onde.io). Verification runs entirely in
the browser; the file never leaves your device.

## Try it against your real Kafka

A 1-week pilot points Witness at your production Kafka and produces
`.owp` files for whichever topic you choose to audit.

📧 [contact@onde.io](mailto:contact@onde.io)

## Layout

```
sales-demo/
├── README.md                  ← this file
├── docker-compose.yml         ← Kafka + Witness + producer
├── witness-config.yaml        ← mounted into the Witness container
├── witness-key/
│   ├── witness.key            ← demo signing key (NOT for production)
│   ├── witness.pub
│   └── README.md
├── synthetic-producer/
│   ├── Dockerfile
│   └── produce.sh             ← publishes 100 payment events
├── output/                    ← .owp files appear here
├── verify-script.sh           ← runs onde-verify against output/*.owp
└── validate-demo.sh           ← used by the Onde team before sending
```

## License

| Artifact          | License                          |
| ----------------- | -------------------------------- |
| Onde Witness      | Business Source License 1.1      |
| Onde Verify (CLI) | Apache License 2.0               |

The verifier is Apache 2.0 on purpose: your auditor must be able to
verify Onde proofs forever, even if Aryamind ceases to exist. Your
audit trail does not depend on a vendor staying alive.
