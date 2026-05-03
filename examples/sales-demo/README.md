# Sales Demo

The 60-second demonstration: synthetic Kafka events flow into Onde
Witness (Kafka flavor), `.owp` files appear in a mounted volume, the
open-source `onde-verify` CLI verifies them.

## Status

Placeholder. Implementation lands in week-6 sub-prompt 06.05 (sales
demo packaging) once the upstream pipeline is real (06.01 input
adapter, 06.02 pipeline, 06.02b output sinks, 06.03 server entry,
06.04 integration tests).

## Intended shape

```
sales-demo/
├── README.md                 (this file, expanded in 06.05)
├── docker-compose.yaml       (Kafka + synthetic producer + Witness + verify)
├── config/
│   └── witness.yaml          (filesystem output by default)
├── output/                   (.owp files appear here, gitignored)
└── verify.sh                 (runs onde-verify against output/*.owp)
```

The image used is `aryamind/onde-witness:0.1.0-kafka` per Option B
distribution. The same image can be re-pointed at S3 by editing
`config/witness.yaml`'s `output.type` field (no rebuild needed).
