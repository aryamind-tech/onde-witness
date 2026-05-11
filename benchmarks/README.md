# Onde Witness — Benchmarks

Component and end-to-end benchmarks for Onde Witness. **Operator-run
only**.

| Script                                  | Config                                    | What it measures                              |
|-----------------------------------------|-------------------------------------------|-----------------------------------------------|
| `scripts/witness-throughput.sh`         | `configs/witness-throughput.yaml`         | Sustained Witness ingest from Kafka           |
| `e2e/scripts/e2e-pipeline.sh`           | `e2e/configs/e2e-pipeline.yaml`           | Full pipeline: publish → .owp → verify        |

Result envelope schema: see
[`onde-store/benchmarks/schema.json`](../../onde-store/benchmarks/schema.json).
The same v1 schema is shared across all repos so reporting / regression
tooling can ingest results uniformly.

## Running

```bash
./benchmarks/scripts/witness-throughput.sh
./benchmarks/e2e/scripts/e2e-pipeline.sh
```

Required commands: `docker`, `docker compose v2`, `jq`, `curl`, `awk`.

## Don'ts

See the "Don'ts" section in
[`onde-store/benchmarks/README.md`](../../onde-store/benchmarks/README.md);
the same hygiene rules apply here.
