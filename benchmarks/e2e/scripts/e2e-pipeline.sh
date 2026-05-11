#!/usr/bin/env bash
#
# e2e-pipeline.sh — end-to-end Onde pipeline benchmark.
#
# Orchestrates: Kafka up → Witness up → loadgen publishes N events →
# wait for all .owp files to land → run verify on every .owp →
# emit a v1 results envelope.
#
# Operator-run only.
#
# Required: docker, jq, awk, curl
# Optional env:
#   EVENT_COUNT          default: 100000
#   RATE_PER_SECOND      default: 1000
#   PAYLOAD_SIZE         default: 1024
#   WAIT_DRAIN_SECONDS   default: 120 (max wait for owp drain)
#   RESULTS_DIR          default: ./benchmarks/e2e/results

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
E2E_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
COMPOSE_FILE="${E2E_DIR}/docker/docker-compose.e2e.yml"
CONFIG_FILE="${E2E_DIR}/configs/e2e-pipeline.yaml"

RESULTS_DIR="${RESULTS_DIR:-${E2E_DIR}/results}"
OWP_DIR="${OWP_DIR:-${E2E_DIR}/owp}"
EVENT_COUNT="${EVENT_COUNT:-100000}"
RATE_PER_SECOND="${RATE_PER_SECOND:-1000}"
PAYLOAD_SIZE="${PAYLOAD_SIZE:-1024}"
WAIT_DRAIN_SECONDS="${WAIT_DRAIN_SECONDS:-120}"

mkdir -p "${RESULTS_DIR}" "${OWP_DIR}"

for cmd in docker jq awk curl; do
    if ! command -v "${cmd}" >/dev/null 2>&1; then
        echo "missing required command: ${cmd}" >&2
        exit 2
    fi
done

if ! docker compose version >/dev/null 2>&1; then
    echo "docker compose v2 plugin is required" >&2
    exit 2
fi

cleanup() {
    echo "[e2e-pipeline] tearing down..."
    docker compose -f "${COMPOSE_FILE}" --profile verify down -v --remove-orphans >/dev/null 2>&1 || true
}
trap cleanup EXIT

export RESULTS_DIR OWP_DIR
export LOADGEN_EVENT_COUNT="${EVENT_COUNT}"
export LOADGEN_RATE_PER_SECOND="${RATE_PER_SECOND}"
export LOADGEN_PAYLOAD_SIZE="${PAYLOAD_SIZE}"

echo "[e2e-pipeline] config: ${CONFIG_FILE}"
echo "[e2e-pipeline] starting Kafka + Witness..."
docker compose -f "${COMPOSE_FILE}" up -d kafka witness

echo "[e2e-pipeline] waiting for health..."
deadline=$(( SECONDS + 180 ))
for n in e2e-kafka e2e-witness; do
    while true; do
        state=$(docker inspect -f '{{.State.Health.Status}}' "${n}" 2>/dev/null || echo "unknown")
        [[ "${state}" == "healthy" ]] && { echo "  ${n}: healthy"; break; }
        if (( SECONDS > deadline )); then
            echo "timeout waiting for ${n}" >&2
            exit 1
        fi
        sleep 2
    done
done

start_ts=$(date +%s)
echo "[e2e-pipeline] producing ${EVENT_COUNT} events @ ${RATE_PER_SECOND}/s..."
docker compose -f "${COMPOSE_FILE}" up --no-deps loadgen
publish_done_ts=$(date +%s)

echo "[e2e-pipeline] waiting up to ${WAIT_DRAIN_SECONDS}s for Witness to drain..."
drain_deadline=$(( SECONDS + WAIT_DRAIN_SECONDS ))
prev_count=-1
stable_iters=0
while (( SECONDS < drain_deadline )); do
    consumed=$(curl -fsS http://localhost:9096/metrics 2>/dev/null \
        | awk '/^onde_witness_events_consumed_total/ { print $2; exit }' || echo 0)
    if [[ "${consumed}" == "${EVENT_COUNT}" ]]; then
        echo "  consumed all ${EVENT_COUNT} events"
        break
    fi
    if [[ "${consumed}" == "${prev_count}" ]]; then
        stable_iters=$(( stable_iters + 1 ))
        # 3 consecutive stable samples = idle; could mean done short or stuck.
        if (( stable_iters >= 3 )) && [[ "${consumed}" -gt 0 ]]; then
            echo "  consumption stable at ${consumed}; assuming drain complete"
            break
        fi
    else
        stable_iters=0
    fi
    prev_count="${consumed}"
    sleep 5
done
drain_done_ts=$(date +%s)

echo "[e2e-pipeline] running verify pass..."
docker compose -f "${COMPOSE_FILE}" --profile verify run --rm verify
verify_done_ts=$(date +%s)

verify_json="${RESULTS_DIR}/verify.json"
verified=$(jq -r '.verified // 0' "${verify_json}" 2>/dev/null || echo 0)
failures=$(jq -r '.failures // 0' "${verify_json}" 2>/dev/null || echo 0)

owp_count=$(find "${OWP_DIR}" -maxdepth 1 -name '*.owp' | wc -l | tr -d ' ')
total_bytes=$(find "${OWP_DIR}" -maxdepth 1 -name '*.owp' -printf '%s\n' 2>/dev/null \
    | awk 'BEGIN { s = 0 } { s += $1 } END { print s }')

ingest_seconds=$(( publish_done_ts - start_ts ))
drain_seconds=$(( drain_done_ts - publish_done_ts ))
verify_seconds=$(( verify_done_ts - drain_done_ts ))
total_seconds=$(( verify_done_ts - start_ts ))

throughput=$(awk -v c="${EVENT_COUNT}" -v s="${ingest_seconds}" \
    'BEGIN { if (s == 0) print 0; else printf "%.2f", c/s }')

# Read e2e latency histogram from the witness if it tracks it.
read_quantile() {
    local q="$1"
    curl -fsS http://localhost:9096/metrics 2>/dev/null \
        | awk -v q="${q}" '
            $0 ~ "onde_witness_kafka_to_owp_latency_seconds.*quantile=\"" q "\"" {
                print $NF; exit
            }'
}
p50=$(read_quantile 0.5); p50=${p50:-0}
p95=$(read_quantile 0.95); p95=${p95:-0}
p99=$(read_quantile 0.99); p99=${p99:-0}
p50_ms=$(awk -v v="${p50}" 'BEGIN { printf "%.2f", v*1000 }')
p95_ms=$(awk -v v="${p95}" 'BEGIN { printf "%.2f", v*1000 }')
p99_ms=$(awk -v v="${p99}" 'BEGIN { printf "%.2f", v*1000 }')

git_commit=$(git -C "${E2E_DIR}/../.." rev-parse HEAD 2>/dev/null || echo "unknown")
timestamp=$(date -u +"%Y-%m-%dT%H:%M:%SZ")
out_file="${RESULTS_DIR}/${timestamp//[:]/-}-e2e-pipeline.json"

jq -n \
    --arg ts "${timestamp}" \
    --arg commit "${git_commit}" \
    --arg cpu "$(uname -p 2>/dev/null || echo unknown)" \
    --arg os "$(uname -sr)" \
    --argjson cpu_count "$(nproc 2>/dev/null || echo 0)" \
    --argjson mem_gb "$(awk '/MemTotal/ { printf "%d", $2 / 1024 / 1024 }' /proc/meminfo 2>/dev/null || echo 0)" \
    --argjson event_count "${EVENT_COUNT}" \
    --argjson rate "${RATE_PER_SECOND}" \
    --argjson payload "${PAYLOAD_SIZE}" \
    --argjson ingest_seconds "${ingest_seconds}" \
    --argjson drain_seconds "${drain_seconds}" \
    --argjson verify_seconds "${verify_seconds}" \
    --argjson total_seconds "${total_seconds}" \
    --argjson throughput "${throughput}" \
    --argjson owp_count "${owp_count:-0}" \
    --argjson total_bytes "${total_bytes:-0}" \
    --argjson verified "${verified:-0}" \
    --argjson failures "${failures:-0}" \
    --argjson p50 "${p50_ms}" \
    --argjson p95 "${p95_ms}" \
    --argjson p99 "${p99_ms}" \
    '{
        "$schema": "https://onde.io/benchmarks/schema/v1",
        version: "1",
        timestamp: $ts,
        git_commit: $commit,
        benchmark: "e2e-pipeline",
        category: "e2e",
        environment: {
            cpu_model: $cpu,
            cpu_count: $cpu_count,
            memory_gb: $mem_gb,
            os: $os,
            jvm: "container",
            node_count: 1,
            instance_type: "local-docker"
        },
        config: {
            event_count: $event_count,
            rate_per_second: $rate,
            payload_size_bytes: $payload
        },
        results: {
            ingest_seconds: $ingest_seconds,
            drain_seconds: $drain_seconds,
            verify_seconds: $verify_seconds,
            total_duration_seconds: $total_seconds,
            throughput_events_per_second: $throughput,
            owp_count: $owp_count,
            total_bytes: $total_bytes,
            verified_files: $verified,
            verify_failures: $failures,
            end_to_end_latency_p50_ms: $p50,
            end_to_end_latency_p95_ms: $p95,
            end_to_end_latency_p99_ms: $p99
        },
        raw_artifacts: ["results/verify.json"]
    }' >"${out_file}"

echo "[e2e-pipeline] wrote ${out_file}"
