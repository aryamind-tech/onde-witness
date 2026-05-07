#!/bin/bash
# Copyright (c) 2026 The Onde Authors.
# Licensed under the Business Source License 1.1.
set -euo pipefail

CONFIG_FILE="${ONDE_WITNESS_CONFIG:-/etc/onde-witness/config.yaml}"

if [ ! -f "$CONFIG_FILE" ]; then
  echo "Config file not found: $CONFIG_FILE"
  echo "Set ONDE_WITNESS_CONFIG or mount config to the default path."
  exit 1
fi

exec java -jar witness-server.jar "$CONFIG_FILE"
