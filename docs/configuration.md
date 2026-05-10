# Onde Witness Configuration Reference

This document describes every field accepted by Onde Witness YAML configuration. Witness is
configured at startup via a YAML file, typically mounted into the container at
`/etc/onde-witness/config.yaml`. The path is the single positional argument to the server
entry point (`witness-server.jar /path/to/config.yaml`).

The config schema is the public contract between the Witness server image and the operator
deploying it. Every field documented below is implemented in the MVP build
(`io.onde:witness-server` 0.1.0-SNAPSHOT). Fields described in early Witness design notes but
not yet implemented are listed under [Planned, not yet implemented](#planned-not-yet-implemented)
so operators don't waste time setting them.

> **MVP scope notice.** The MVP config is intentionally minimal: identity + one log + one
> input + one output + a rotation policy. Multi-log, encrypted signing keys, observability
> tuning, and most output-side knobs (file mode, S3 storage class, SSE, etc.) are post-MVP.
> See [Planned, not yet implemented](#planned-not-yet-implemented) below for the deferred list.

## Minimal configuration

The smallest valid config that produces a working Witness:

```yaml
identity:
  instance_id: dev-witness
  signing_key_path: /etc/onde-witness/keys/witness.key

log: payments

input:
  type: kafka
  bootstrap_servers: ["localhost:9092"]
  topics: ["payments"]
  consumer_group: dev-witness-payments

output:
  type: filesystem
  path: /var/lib/onde-witness/output

rotation:
  interval: PT1H
```

Every required field is present. Witness with this config:

- Loads the unencrypted EC P-256 signing key at `/etc/onde-witness/keys/witness.key`.
- Consumes the `payments` topic from a single broker, starting from the earliest offset for
  consumer group `dev-witness-payments`.
- Writes one `.owp` file per hour into `/var/lib/onde-witness/output`.

## Configuration sections

### `identity`

Witness identity — the instance ID embedded in produced `.owp` files and the path to the
ECDSA P-256 signing key whose signature authenticates them.

```yaml
identity:
  instance_id: prod-witness-eu-1
  signing_key_path: /etc/onde-witness/keys/witness.key
```

| Field                          | Type   | Required | Default | Notes |
|--------------------------------|--------|----------|---------|-------|
| `instance_id`                  | string | yes      | —       | Non-blank. Stamped into `.owp` headers; visible to `onde-verify`. Operationally distinct Witness instances must use distinct IDs. |
| `signing_key_path`             | string | conditional | —    | Non-blank when present. Filesystem path readable by the server process. PEM-encoded EC private key (P-256 / `prime256v1`). **Must be unencrypted at MVP** — see the [planned](#planned-not-yet-implemented) section for the encrypted-key roadmap. Required UNLESS the new `signing.type: pkcs11` block (D52) is supplied. |
| `signing.type`                 | enum   | no       | (implicit `software`) | One of `software` or `pkcs11`. `software` is implied when only `signing_key_path` is set (legacy / default). `pkcs11` opts into hardware-backed signing (D52, see below). |
| `signing.pkcs11.library`       | string | when `signing.type=pkcs11` | — | Absolute path to the vendor PKCS#11 shared library. Examples: `/usr/lib/softhsm/libsofthsm2.so` (SoftHSM2 dev), `/usr/lib/libCloudHsmPkcs11.so` (AWS CloudHSM), the GCP Cloud HSM plugin, the Azure Dedicated HSM vendor library. |
| `signing.pkcs11.slot`          | int    | when `signing.type=pkcs11` | `0` | Numeric PKCS#11 slot id. Most cloud HSMs expose one slot per cluster; SoftHSM2 typically uses slot 0 after `softhsm2-util --init-token --free`. |
| `signing.pkcs11.pin_env`       | string | when `signing.type=pkcs11` | — | Name of the env var holding the user PIN. The PIN is **never inline in YAML** — read from the named env var at startup so secrets don't leak via `cat /etc/onde/*.yml`. |
| `signing.pkcs11.key_alias`     | string | when `signing.type=pkcs11` | — | `CKA_LABEL` of the private-key object on the token (typically created by `onde key gen --pkcs11 --alias=<name>`). |

**Security note.** The signing key authenticates every event Witness emits. Treat
`signing_key_path` like any production secret — readable only by the Witness UID, never
checked into source control, mounted from a Kubernetes Secret / Vault / KMS in production.

**Hardware-backed signing example (D52, prompt 09.16).** REPLACE the `signing_key_path`
field with a `signing` block to opt into PKCS#11:

```yaml
identity:
  instance_id: prod-witness-eu-1
  signing:
    type: pkcs11
    pkcs11:
      library: /usr/lib/softhsm/libsofthsm2.so   # SoftHSM2 dev path
      slot: 0
      pin_env: HSM_PIN
      key_alias: onde-producer-key
```

The two configurations are mutually exclusive: at startup the Witness validates that
exactly one of `signing_key_path` / `signing.type: pkcs11` is set and refuses to launch
otherwise. See the dedicated setup guide at
[`docs/pkcs11-setup.md`](pkcs11-setup.md) for SoftHSM2 (development) and AWS CloudHSM
(production) walkthroughs.

### `log`

The producer log identifier this Witness instance is responsible for. Stamped into every
`.owp` file's subject metadata.

```yaml
log: payments
```

| Field | Type   | Required | Default | Notes |
|-------|--------|----------|---------|-------|
| `log` | string | yes      | —       | Non-blank. Free-form identifier — typically the source-system topic / stream name. One Witness instance handles one log; multi-log Witness is post-MVP. |

### `input`

Input adapter — where Witness reads source events from. The `type` field is a discriminator
that selects which adapter parses the rest of the block.

For MVP, only `kafka` is supported (provided by the `adapters-kafka-bridge` module via Java
`ServiceLoader` registration on `EventSourceFactory`).

```yaml
input:
  type: kafka
  bootstrap_servers: ["broker1:9092", "broker2:9092", "broker3:9092"]
  topics: ["payments"]
  consumer_group: onde-witness-payments
  starting_offset: earliest
  poll_timeout_ms: 1000
  max_poll_records: 500
  security:
    security.protocol: SASL_SSL
    sasl.mechanism: SCRAM-SHA-512
    sasl.jaas.config: >-
      org.apache.kafka.common.security.scram.ScramLoginModule required
      username="witness-consumer" password="${WITNESS_KAFKA_PASSWORD}";
    ssl.truststore.location: /etc/onde-witness/kafka/truststore.jks
    ssl.truststore.password: ${WITNESS_KAFKA_TRUSTSTORE_PASSWORD}
```

| Field                | Type            | Required | Default | Notes |
|----------------------|-----------------|----------|---------|-------|
| `type`               | string          | yes      | —       | Non-blank. Must be `kafka` at MVP. The discriminator picks an `EventSourceFactory` via `ServiceLoader`; a typo here surfaces a clear error at startup listing the registered factories. |
| `bootstrap_servers`  | list of strings | yes      | —       | Non-empty. Kafka broker addresses. |
| `topics`             | list of strings | yes      | —       | Non-empty. One or more Kafka topics to consume. The MVP wires multi-topic input but downstream `.owp` files carry a single `log` identifier (see `log` field above) — typically only one topic is listed. |
| `consumer_group`     | string          | yes      | —       | Non-blank. Kafka consumer group ID. Witness commits offsets to Kafka on a per-group basis; restarting Witness with the same `consumer_group` resumes from the last committed offset. Multiple Witness instances sharing the same `consumer_group` divide partitions between them. |
| `starting_offset`    | enum            | no       | `earliest` | `earliest` or `latest`. Where to start reading when no committed offset exists for `consumer_group`. Once an offset is committed, this value is ignored on restart. |
| `poll_timeout_ms`    | int             | no       | `1000`  | Must be > 0. How long the consumer's `poll()` call blocks waiting for records each iteration. |
| `max_poll_records`   | int             | no       | `500`   | Must be > 0. Maximum number of records returned in a single `poll()` call. Maps to Kafka client `max.poll.records`. |
| `security`           | map             | no       | `{}`    | **Pass-through map** of arbitrary Kafka client properties — keys and values are forwarded verbatim into the `KafkaConsumer` configuration. Use this for SASL, SSL/TLS, custom serializers, and any other Kafka-specific tuning. The Witness server does not interpret or validate keys in this map; misspellings surface as Kafka client errors at startup. |

**Offset commit semantics.** Witness disables Kafka's auto-commit and only commits offsets
after the `.owp` file containing the events those offsets represent has been durably written
to the configured output. A crash mid-rotation re-delivers the un-acked events from the last
durable rotation; the resulting `.owp` file is byte-identical to one produced by a non-crashing
instance for the same offset range.

**Multi-instance scaling.** Witness instances sharing a `consumer_group` divide partitions
between them. To scale horizontally, add another Witness instance with the same group ID; to
shrink, stop one. Kafka's group rebalance protocol handles partition reassignment.

### `output`

Output destination — where `.owp` files are written. The `type` discriminator selects the
output adapter.

For MVP, two outputs are supported: `filesystem` (provided by `witness-core`) and `s3`
(provided by `witness-sink-s3`).

#### `output.filesystem`

```yaml
output:
  type: filesystem
  path: /var/lib/onde-witness/output
```

| Field  | Type   | Required | Default | Notes |
|--------|--------|----------|---------|-------|
| `type` | string | yes      | —       | Must be `filesystem`. |
| `path` | string | yes      | —       | Non-blank. Directory that exists and is writable by the Witness UID. Witness writes `<root-hash>.owp.tmp`, `fsync`s it, then renames to `<root-hash>.owp` — atomic on POSIX. |

#### `output.s3`

```yaml
output:
  type: s3
  bucket: customer-audit-trail
  region: eu-west-1
  prefix: onde-witness/eu-prod/
  endpoint_override: null   # null for AWS S3; set for MinIO / Backblaze / DigitalOcean Spaces
  access_key: null          # null = use AWS default credential chain (preferred on EC2/EKS)
  secret_key: null
```

| Field               | Type   | Required | Default | Notes |
|---------------------|--------|----------|---------|-------|
| `type`              | string | yes      | —       | Must be `s3`. |
| `bucket`            | string | yes      | —       | Non-blank. S3 bucket name. Must exist; Witness must have write access. |
| `region`            | string | yes      | —       | Non-blank. AWS region (e.g. `eu-west-1`). |
| `prefix`            | string | no       | `""`    | Key prefix prepended to every uploaded `.owp` file. Useful for grouping by year, region, environment. |
| `endpoint_override` | string | no       | absent  | For S3-compatible services (MinIO, Backblaze B2, DigitalOcean Spaces). Leave unset for AWS S3 itself. |
| `access_key`        | string | no       | absent  | If both `access_key` and `secret_key` are set, Witness uses static credentials. Otherwise the AWS default credential provider chain is used (instance profile / environment variables / `~/.aws/credentials`). Static credentials in YAML are **not recommended** in production — prefer instance profiles. |
| `secret_key`        | string | no       | absent  | See `access_key`. |

**Authentication, recommended order.** (1) IAM instance profile on EC2/EKS (no config
needed). (2) Standard AWS env vars `AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` picked up by
the default credential chain. (3) Explicit `access_key` / `secret_key` in YAML — only when
the deployment environment cannot supply credentials any other way.

### `resilience`

Resilience tuning for the Witness external dependencies — the input-source poll loop (Kafka,
CDC) and the output writer (S3, filesystem). All fields are optional; an absent block routes to
production-grade defaults. See SPEC_DECISIONS.md D54 for the rationale on the chosen patterns.

```yaml
resilience:
  kafka_poll:
    max_attempts: 10
    initial_backoff_ms: 100
    max_backoff_ms: 5000
    attempt_timeout_ms: 30000
    multiplier: 2.0
  s3_write:
    max_attempts: 5
    initial_backoff_ms: 500
    max_backoff_ms: 30000
    attempt_timeout_ms: 60000
    multiplier: 2.0
```

| Field                                        | Type   | Required | Default | Notes |
|----------------------------------------------|--------|----------|---------|-------|
| `kafka_poll.max_attempts`                    | int    | no       | `10`    | Inclusive upper bound on poll-loop restart attempts. Must be >= 1. |
| `kafka_poll.initial_backoff_ms`              | long   | no       | `100`   | Backoff after the first failure. Must be > 0. |
| `kafka_poll.max_backoff_ms`                  | long   | no       | `5000`  | Cap on exponential backoff growth. Must be >= `initial_backoff_ms`. |
| `kafka_poll.attempt_timeout_ms`              | long   | no       | `30000` | Per-attempt time bound. Wall-clock total can exceed this across attempts. |
| `kafka_poll.multiplier`                      | double | no       | `2.0`   | Exponential growth factor. Must be >= 1.0 (constant backoff is an anti-pattern — thundering-herd). |
| `s3_write.max_attempts`                      | int    | no       | `5`     | Inclusive upper bound on write retry attempts. |
| `s3_write.initial_backoff_ms`                | long   | no       | `500`   | Initial backoff for S3 transient failures. |
| `s3_write.max_backoff_ms`                    | long   | no       | `30000` | Cap on backoff growth (30 s). |
| `s3_write.attempt_timeout_ms`                | long   | no       | `60000` | Per-attempt time bound (60 s default — tuned for multipart uploads). |
| `s3_write.multiplier`                        | double | no       | `2.0`   | Exponential growth factor. |

**Retryable classification.** Witness retries network-shaped exceptions
(`SocketException`, `InterruptedIOException`, `TimeoutException`, `ClosedChannelException`),
HTTP 5xx and 429 responses, and AWS SDK exceptions whose simple class name ends in
`RetryableException`. It does NOT retry `IllegalArgumentException`, `NullPointerException`, or
HTTP 4xx (other than 429) — retrying these is amplification, not resilience.

**Metrics.** The witness exports the following Micrometer counters; operators wire them through
their preferred meter registry (Prometheus, OTel, CloudWatch):

- `onde_witness_kafka_poll_retries_total`
- `onde_witness_kafka_poll_failures_total`
- `onde_witness_s3_write_retries_total`
- `onde_witness_s3_write_failures_total`
- `onde_witness_s3_write_timeouts_total`

A rising retry rate signals network instability; a non-zero failure rate signals a sustained
upstream outage that exhausted the retry budget.

### `rotation`

Rotation policy — when Witness closes the in-progress `.owp` file and starts a new one.

```yaml
rotation:
  interval: PT1H            # ISO-8601 duration; absent disables time-based rotation
  max_event_count: 10000    # 0 disables count-based rotation
  max_size_mb: 100          # 0 disables size-based rotation
```

| Field              | Type     | Required | Default | Notes |
|--------------------|----------|----------|---------|-------|
| `interval`         | Duration | one of three | absent  | ISO-8601 duration string (`PT1H` = 1 hour, `PT15M` = 15 minutes, `P1D` = 1 day). Absent / null disables time-based rotation. |
| `max_event_count`  | long     | one of three | `0`     | Must be ≥ 0. `0` disables count-based rotation. |
| `max_size_mb`      | long     | one of three | `0`     | Must be ≥ 0. `0` disables size-based rotation. Internally converted to bytes. |

**At least one bound is required.** A config with all three of `interval` absent,
`max_event_count: 0`, and `max_size_mb: 0` is rejected at startup — without a rotation
trigger, Witness would never produce an `.owp` file.

When multiple bounds are set, **whichever fires first** triggers rotation.

### `segment_rotation_utc_hour` and `segment_max_bytes` (top-level, D43)

Two top-level fields that mirror the producer-side `OndeNodeServerConfig` knobs of the same
name. They control segment rotation alignment between the Witness `.owp` files and the
producer's segment files (D43, see `onde/docs/SPEC_DECISIONS.md` D43 for the cross-side
alignment rationale). Both fields are optional; defaults match the producer side so configs
that omit them stay aligned out of the box.

```yaml
segment_rotation_utc_hour: 0          # optional — UTC hour-of-day for daily segment rotation
segment_max_bytes: 134217728          # optional — soft cap on segment size in bytes (128 MiB)
```

| Field                       | Type | Required | Default       | Notes |
|-----------------------------|------|----------|---------------|-------|
| `segment_rotation_utc_hour` | int  | no       | `0`           | Must be `0..23`. UTC hour-of-day at which a daily segment rotation is anchored. Mirrors the producer's `OndeNodeServerConfig.segmentRotationUtcHour`. Set to the same value the upstream producer uses. |
| `segment_max_bytes`         | long | no       | `134217728` (128 MiB) | Must be `> 1048576` (1 MiB). Soft cap on segment size in bytes. Mirrors the producer's `OndeNodeServerConfig.segmentMaxBytes`. Set to the same value the upstream producer uses. |

**Why expose these on the Witness side?** The Witness runs offline alignment checks against
the producer's segment metadata; if the two sides disagree on rotation timing or size cap,
alignment diagnostics surface false positives. Keeping the YAML knobs symmetric makes the
matching trivial. See SPEC_DECISIONS.md D43 for the wider design.

## Environment variables

The MVP exposes no Witness-side environment-variable override mechanism. All Witness
configuration is read from the YAML file at startup.

For Kafka secrets, use the standard Kafka client `${ENV_VAR}` substitution syntax inside the
`input.security` map (Kafka clients support this natively). Example:

```yaml
input:
  security:
    sasl.jaas.config: >-
      org.apache.kafka.common.security.plain.PlainLoginModule required
      username="witness" password="${WITNESS_KAFKA_PASSWORD}";
```

For AWS S3 credentials, prefer IAM instance profiles or the standard
`AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` env vars (picked up by the default credential
chain) over embedding credentials in YAML.

## Validation

Witness validates the entire config at startup before consuming any events. Invalid config
produces a fail-fast `ConfigException` with a specific message. Common errors:

| Error message | Cause | Fix |
|---|---|---|
| `Failed to read Witness config from <path>` | File missing, unreadable, or malformed YAML | Confirm path is mounted into the container; check YAML syntax with `yamllint` |
| `identity.instance_id must not be blank` | `instance_id` empty or absent | Set `identity.instance_id` |
| `identity.signing_key_path must not be blank` | `signing_key_path` empty or absent | Set `identity.signing_key_path` to a readable PEM file |
| `config.log must not be blank` | `log:` field missing or empty | Set the top-level `log:` field |
| `config.input.type must be set` | `input:` block missing or `type:` absent | Set `input.type: kafka` |
| `config.output.type must be set` | `output:` block missing or `type:` absent | Set `output.type` to `filesystem` or `s3` |
| `rotation must have at least one bound (interval, max_event_count, or max_size_mb)` | All three rotation fields are zero / absent | Set at least one rotation trigger |
| `segment_rotation_utc_hour must be 0..23, got <n>` | `segment_rotation_utc_hour` outside the valid hour range | Set a value in `0..23` (UTC hour-of-day) |
| `segment_max_bytes must be > 1048576 (1 MiB), got <n>` | `segment_max_bytes` is too small (or zero / negative) | Set `segment_max_bytes` to a value larger than 1 MiB; default is 128 MiB |
| `bootstrapServers must not be empty` | Kafka `bootstrap_servers` is `[]` | Set at least one broker address |
| `topics must not be empty` | Kafka `topics` is `[]` | Set at least one topic |
| `filesystem output requires a non-empty 'path' field` | `output.path` missing | Set `output.path` to a writable directory |
| `s3 output requires a non-empty 'bucket' field` | `output.bucket` missing | Set `output.bucket` |
| `s3 output requires a non-empty 'region' field` | `output.region` missing | Set `output.region` |
| `Unknown EventSourceFactory: <type>` | `input.type` doesn't match any registered factory | At MVP, must be `kafka`. Check the Witness image flavor matches your input system. |
| `Unknown ProofWriterFactory: <type>` | `output.type` doesn't match any registered factory | Must be `filesystem` or `s3`. The s3 factory is in `witness-sink-s3`; confirm it's on the classpath of the image flavor. |

The YAML loader is configured with `FAIL_ON_UNKNOWN_PROPERTIES` enabled — a misspelled top-
level key (e.g. `iduentity:` instead of `identity:`) fails at startup rather than silently
falling through to defaults.

## Example configurations

### Local development (filesystem output, plaintext Kafka)

```yaml
identity:
  instance_id: dev-witness
  signing_key_path: ./witness-key/witness.key

log: orders

input:
  type: kafka
  bootstrap_servers: ["localhost:9092"]
  topics: ["orders"]
  consumer_group: dev-witness-orders
  starting_offset: earliest

output:
  type: filesystem
  path: ./output

rotation:
  interval: PT1M          # rotate every minute for fast feedback during dev
  max_event_count: 1000
```

### Production EU deployment (S3 output, SASL_SSL Kafka, multi-instance)

```yaml
identity:
  instance_id: prod-witness-eu-1
  signing_key_path: /etc/onde-witness/keys/witness.key

log: payments

input:
  type: kafka
  bootstrap_servers:
    - kafka-1.eu-prod.internal:9093
    - kafka-2.eu-prod.internal:9093
    - kafka-3.eu-prod.internal:9093
  topics: ["payments-prod"]
  consumer_group: onde-witness-payments-prod
  starting_offset: earliest
  max_poll_records: 1000
  security:
    security.protocol: SASL_SSL
    sasl.mechanism: SCRAM-SHA-512
    sasl.jaas.config: >-
      org.apache.kafka.common.security.scram.ScramLoginModule required
      username="onde-witness" password="${WITNESS_KAFKA_PASSWORD}";
    ssl.truststore.location: /etc/onde-witness/kafka/truststore.jks
    ssl.truststore.password: ${WITNESS_KAFKA_TRUSTSTORE_PASSWORD}

output:
  type: s3
  bucket: customer-onde-audit-trail
  region: eu-west-1
  prefix: payments/2026/

rotation:
  interval: PT1H
  max_size_mb: 100
```

Run multiple instances of this config (with distinct `instance_id` values) to scale
horizontally; the shared `consumer_group` divides partitions between them.

### Sales demo (matches `examples/sales-demo/witness-config.yaml`)

```yaml
identity:
  instance_id: demo-witness
  signing_key_path: /witness-key/witness.key

log: orders

input:
  type: kafka
  bootstrap_servers: ["kafka:9092"]
  topics: ["orders"]
  consumer_group: demo-witness-orders
  starting_offset: earliest

output:
  type: filesystem
  path: /output

rotation:
  interval: PT10S         # rotate every 10 seconds — demo wants visible output fast
  max_event_count: 100
```

This is the config the 60-second `docker compose up` demo loads — see
`examples/sales-demo/README.md`.

## Planned, not yet implemented

The following knobs appear in some early Witness design notes but are **not** part of the
0.1.0-SNAPSHOT config schema. Setting them in YAML produces an `UnrecognizedPropertyException`
at startup (the loader has `FAIL_ON_UNKNOWN_PROPERTIES` enabled). They are listed here so
operators do not waste time wiring them up.

- **Encrypted signing keys (passphrase-protected).** Not supported at MVP — `IdentityLoader`
  rejects encrypted PEMs outright. Customer demand will trigger implementation in a future
  minor release; the YAML field will be reintroduced at that point.
- **`output.filesystem.filename_template`, `file_mode`, `directory_mode`.** Filesystem
  writer uses the root hash as the filename and inherits the process umask for permissions.
- **`output.s3.sse`, `storage_class`, `multipart_threshold_mb`.** S3 writer uses bucket
  defaults for encryption and storage class; AWS SDK chooses multipart upload size
  automatically. Tune via the S3 bucket policy / lifecycle rules if needed.
- **`proof_pipeline` block.** Buffer sizing, WAL, signature-algorithm selection, and OWP
  format version are compile-time / hard-coded today. No runtime tuning is exposed.
- **`observability` block.** Logging level / format, Prometheus metrics endpoint, health
  endpoints, and OpenTelemetry tracing are not yet runtime-configurable. Logging today is
  via the SLF4J binding bundled in the image (defaults to JSON on `stdout`).
- **`output.rotation`.** Rotation is a top-level block, not nested inside `output`. The
  per-output-rotation override mentioned in early designs was dropped — one rotation
  policy applies across all outputs.
- **Generic `WITNESS_<SECTION>_<FIELD>` env-var override pattern.** Not implemented. For
  Kafka secrets, use Kafka's native `${ENV_VAR}` substitution syntax inside
  `input.security`; for AWS, use IAM or the standard AWS env vars.
- **Witness-side `time_anchor` stanza (D50, RFC 3161).** External time anchoring ships on
  the Store-side path only in v0.1.0 (`DefaultStoreAnchorEmitter` wired by
  `OndeNodeServer`). The witness-side YAML stanza, scheduler, and SPIs were removed in F-19
  (prompt 09.07.6, 2026-05-11) to avoid the "scaffolding declared but never wired" anti-
  pattern — Witness `.owp` files do not carry a per-leaf `schema_hash`, so anchor leaves
  cannot be discovered by the verifier from a witness file in v0.1.0. Re-introduction is
  scheduled with a witness OWP format bump (post-MVP, customer-driven).

When customer requests prove a deferred field is necessary, it lands in a future Witness
release; until then the MVP scope stays disciplined.

## See also

- `examples/sales-demo/witness-config.yaml` — the live-running 60-second demo config
- `witness-server/src/main/java/io/onde/witness/server/WitnessServerConfig.java` — the
  Java record this YAML is bound to
- `witness-server/src/main/java/io/onde/witness/server/WitnessConfigLoader.java` — the
  YAML loader (`com.fasterxml.jackson.dataformat.yaml.YAMLMapper`)
