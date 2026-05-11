#!/usr/bin/env bash
#
# witness-throughput.sh — Onde Witness throughput benchmark.
#
# Provisions a 3-broker Kafka cluster + Witness instance, pre-loads
# the topic, then measures sustained Witness consumption rate for a
# fixed window. Emits a v1 results envelope to benchmarks/results/.
#
# Operator-run only. CI does not invoke this script — see
# BENCHMARKS.md.
#
# Required env: docker, jq, curl
# Optional env:
#   WITNESS_IMAGE, PRELOAD_IMAGE
#   KAFKA_TOPIC                 default: onde-bench
#   KAFKA_PARTITIONS            default: 10
#   PRELOAD_EVENT_COUNT         default: 10_000_000
#   PRELOAD_PAYLOAD_SIZE        default: 1024
#   DURATION_SECONDS            default: 60
#   WARMUP_SECONDS              default: 60
#   RESULTS_DIR                 default: ./benchmarks/results

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BENCH_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
COMPOSE_FILE="${BENCH_DIR}/docker/docker-compose.witness.yml"
CONFIG_FILE="${BENCH_DIR}/configs/witness-throughput.yaml"

RESULTS_DIR="${RESULTS_DIR:-${BENCH_DIR}/results}"
DURATION_SECONDS="${DURATION_SECONDS:-60}"
WARMUP_SECONDS="${WARMUP_SECONDS:-60}"
KAFKA_TOPIC="${KAFKA_TOPIC:-onde-bench}"

mkdir -p "${RESULTS_DIR}"

for cmd in docker jq curl; do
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
    echo "[witness-throughput] tearing down..."
    docker compose -f "${COMPOSE_FILE}" down -v --remove-orphans >/dev/null 2>&1 || true
}
trap cleanup EXIT

export WITNESS_IMAGE="${WITNESS_IMAGE:-ghcr.io/aryamind-tech/onde-witness-server:0.1.0-SNAPSHOT}"
export PRELOAD_IMAGE="${PRELOAD_IMAGE:-ghcr.io/aryamind-tech/onde-loadgen:0.1.0-SNAPSHOT}"
export KAFKA_TOPIC
export KAFKA_PARTITIONS="${KAFKA_PARTITIONS:-10}"
export PRELOAD_EVENT_COUNT="${PRELOAD_EVENT_COUNT:-10000000}"
export PRELOAD_PAYLOAD_SIZE="${PRELOAD_PAYLOAD_SIZE:-1024}"
export RESULTS_DIR

echo "[witness-throughput] config: ${CONFIG_FILE}"
echo "[witness-throughput] starting Kafka cluster..."
docker compose -f "${COMPOSE_FILE}" up -d kafka-1 kafka-2 kafka-3

echo "[witness-throughput] waiting for Kafka health..."
deadline=$(( SECONDS + 180 ))
for n in kafka-1 kafka-2 kafka-3; do
    while true; do
        state=$(docker inspect -f '{{.State.Health.Status}}' "${n}" 2>/dev/null || echo "unknown")
        if [[ "${state}" == "healthy" ]]; then
            echo "  ${n}: healthy"
            break
        fi
        if (( SECONDS > deadline )); then
            echo "timeout waiting for ${n}" >&2
            exit 1
        fi
        sleep 2
    done
done

echo "[witness-throughput] preloading ${PRELOAD_EVENT_COUNT} events to topic ${KAFKA_TOPIC}..."
docker compose -f "${COMPOSE_FILE}" up --no-deps preload

echo "[witness-throughput] starting Witness..."
docker compose -f "${COMPOSE_FILE}" up -d witness
sleep 5

baseline_consumed=$(curl -fsS http://localhost:9095/metrics 2>/dev/null \
    | awk '/^onde_witness_events_consumed_total/ { print $2; exit }' || echo 0)
baseline_owp=$(curl -fsS http://localhost:9095/metrics 2>/dev/null \
    | awk '/^onde_witness_owp_files_written_total/ { print $2; exit }' || echo 0)

echo "[witness-throughput] warming up for ${WARMUP_SECONDS}s..."
sleep "${WARMUP_SECONDS}"

start_consumed=$(curl -fsS http://localhost:9095/metrics 2>/dev/null \
    | awk '/^onde_witness_events_consumed_total/ { print $2; exit }' || echo 0)
start_owp=$(curl -fsS http://localhost:9095/metrics 2>/dev/null \
    | awk '/^onde_witness_owp_files_written_total/ { print $2; exit }' || echo 0)
start_ts=$(date +%s)

echo "[witness-throughput] measuring for ${DURATION_SECONDS}s..."
sleep "${DURATION_SECONDS}"

end_consumed=$(curl -fsS http://localhost:9095/metrics 2>/dev/null \
    | awk '/^onde_witness_events_consumed_total/ { print $2; exit }' || echo 0)
end_owp=$(curl -fsS http://localhost:9095/metrics 2>/dev/null \
    | awk '/^onde_witness_owp_files_written_total/ { print $2; exit }' || echo 0)
end_ts=$(date +%s)

elapsed=$(( end_ts - start_ts ))
consumed_delta=$(awk -v a="${end_consumed}" -v b="${start_consumed}" 'BEGIN { print a-b }')
owp_delta=$(awk -v a="${end_owp}" -v b="${start_owp}" 'BEGIN { print a-b }')

events_per_second=$(awk -v c="${consumed_delta}" -v s="${elapsed}" \
    'BEGIN { if (s == 0) print 0; else printf "%.2f", c/s }')
owp_per_second=$(awk -v c="${owp_delta}" -v s="${elapsed}" \
    'BEGIN { if (s == 0) print 0; else printf "%.2f", c/s }')

# E2E latency histogram: read p50 / p95 / p99 from the witness metric
# (onde_witness_kafka_to_owp_latency_seconds — Prometheus summary).
read_quantile() {
    local q="$1"
    curl -fsS http://localhost:9095/metrics 2>/dev/null \
        | awk -v q="${q}" '
            $0 ~ "onde_witness_kafka_to_owp_latency_seconds.*quantile=\"" q "\"" {
                # second-to-last whitespace token = numeric value
                print $NF; exit
            }'
}
p50=$(read_quantile 0.5)
p95=$(read_quantile 0.95)
p99=$(read_quantile 0.99)
p50=${p50:-0}
p95=${p95:-0}
p99=${p99:-0}

# Convert to ms (Prometheus seconds-based summary).
p50_ms=$(awk -v v="${p50}" 'BEGIN { printf "%.2f", v*1000 }')
p95_ms=$(awk -v v="${p95}" 'BEGIN { printf "%.2f", v*1000 }')
p99_ms=$(awk -v v="${p99}" 'BEGIN { printf "%.2f", v*1000 }')

# Container resource usage at the end of the window.
stats=$(docker stats --no-stream --format '{{.CPUPerc}}|{{.MemUsage}}' witness)
cpu_pct=$(printf '%s' "${stats}" | cut -d'|' -f1 | tr -d '% ')
mem_str=$(printf '%s' "${stats}" | cut -d'|' -f2)

git_commit=$(git -C "${BENCH_DIR}/.." rev-parse HEAD 2>/dev/null || echo "unknown")
timestamp=$(date -u +"%Y-%m-%dT%H:%M:%SZ")
out_file="${RESULTS_DIR}/${timestamp//[:]/-}-witness-throughput.json"

jq -n \
    --arg ts "${timestamp}" \
    --arg commit "${git_commit}" \
    --arg cpu "$(uname -p 2>/dev/null || echo unknown)" \
    --arg os "$(uname -sr)" \
    --arg memstr "${mem_str}" \
    --argjson cpu_count "$(nproc 2>/dev/null || echo 0)" \
    --argjson mem_gb "$(awk '/MemTotal/ { printf "%d", $2 / 1024 / 1024 }' /proc/meminfo 2>/dev/null || echo 0)" \
    --argjson duration "${DURATION_SECONDS}" \
    --argjson payload "${PRELOAD_PAYLOAD_SIZE}" \
    --argjson events_per_second "${events_per_second}" \
    --argjson owp_per_second "${owp_per_second}" \
    --argjson p50 "${p50_ms}" \
    --argjson p95 "${p95_ms}" \
    --argjson p99 "${p99_ms}" \
    --argjson cpu_pct "${cpu_pct:-0}" \
    '{
        "$schema": "https://onde.io/benchmarks/schema/v1",
        version: "1",
        timestamp: $ts,
        git_commit: $commit,
        benchmark: "witness-throughput",
        category: "component",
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
            duration_seconds: $duration,
            payload_size_bytes: $payload
        },
        results: {
            events_consumed_per_second: $events_per_second,
            owp_files_written_per_second: $owp_per_second,
            end_to_end_latency_p50_ms: $p50,
            end_to_end_latency_p95_ms: $p95,
            end_to_end_latency_p99_ms: $p99,
            cpu_percent: $cpu_pct,
            memory_usage: $memstr
        },
        raw_artifacts: []
    }' >"${out_file}"

echo "[witness-throughput] wrote ${out_file}"
