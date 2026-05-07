#!/bin/bash
# Copyright (c) 2026 The Onde Authors.
# Licensed under the Business Source License 1.1.
#
# Produces synthetic payment events to a Kafka topic for the sales demo.
set -euo pipefail

: "${KAFKA_BROKER:?KAFKA_BROKER must be set}"
: "${TOPIC:?TOPIC must be set}"
: "${EVENT_COUNT:=100}"

echo "Waiting for Kafka at ${KAFKA_BROKER}..."
until kafka-topics --bootstrap-server "${KAFKA_BROKER}" --list >/dev/null 2>&1; do
  sleep 2
done

echo "Producing ${EVENT_COUNT} events to topic ${TOPIC}..."
for i in $(seq 1 "${EVENT_COUNT}"); do
  printf '{"event_id": %d, "amount": %d, "timestamp": "%s"}\n' \
    "${i}" "$((i * 10))" "$(date -Iseconds)"
done | kafka-console-producer \
  --bootstrap-server "${KAFKA_BROKER}" \
  --topic "${TOPIC}"

echo "Done. ${EVENT_COUNT} events produced to ${TOPIC}."
