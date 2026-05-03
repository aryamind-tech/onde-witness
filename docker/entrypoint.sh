#!/bin/bash
# Copyright (c) 2026 The Onde Authors.
# Licensed under the Business Source License 1.1.
set -euo pipefail

CONFIG_FILE="${ONDE_WITNESS_CONFIG:-/etc/onde-witness/config.yaml}"

# For week-6 sub-prompt 06.03 the server consumes a YAML config; the
# scaffold image launches the placeholder main without a config to confirm
# the SPI discovery wiring works end-to-end. Once 06.03 lands, restore
# the config-file precondition (commented below).
#
# if [ ! -f "$CONFIG_FILE" ]; then
#   echo "Config file not found: $CONFIG_FILE"
#   echo "Set ONDE_WITNESS_CONFIG or mount config to default path."
#   exit 1
# fi
# exec java -jar witness-server.jar --config="$CONFIG_FILE"

exec java -jar witness-server.jar
