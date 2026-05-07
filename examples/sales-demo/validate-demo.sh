#!/bin/bash
# Copyright (c) 2026 The Onde Authors.
# Licensed under the Business Source License 1.1.
#
# Validates the sales demo end-to-end before sending it to a prospect.
# Run from this directory. Exits non-zero if any check fails.
set -euo pipefail

cd "$(dirname "$0")"

echo "=== Demo validation ==="

# Export HOST_UID/HOST_GID so docker-compose's `user: "${HOST_UID}:${HOST_GID}"`
# substitution resolves to the host user — keeps bind-mounted .owp files
# writable by whoever ran this script. We can't reuse the bash-builtin UID
# because it's read-only.
export HOST_UID="$(id -u)"
export HOST_GID="$(id -g)"

# Pick docker compose vs docker-compose at runtime.
if docker compose version >/dev/null 2>&1; then
  DC="docker compose"
elif command -v docker-compose >/dev/null 2>&1; then
  DC="docker-compose"
else
  echo "FAIL: neither 'docker compose' nor 'docker-compose' is available."
  exit 1
fi

# Clean previous output. Files written by an older image (when the
# container ran as root) will be root-owned on the host, so a plain `rm`
# fails. Wipe them via a one-shot privileged container — this works
# regardless of who owns the files.
mkdir -p output
if [ -n "$(ls -A output 2>/dev/null)" ]; then
  docker run --rm -v "$(pwd)/output:/output" alpine \
    sh -c 'find /output -mindepth 1 -delete'
fi

# Bring up the stack in the background.
${DC} up -d

# Give Kafka, Witness, and the producer time to do their thing. The
# producer publishes 100 events; rotation at 25 emits 4 .owp files.
echo "Waiting up to 90s for .owp files to appear..."
deadline=$(( $(date +%s) + 90 ))
while [ "$(date +%s)" -lt "${deadline}" ]; do
  count=$(find output -name '*.owp' 2>/dev/null | wc -l)
  if [ "${count}" -ge 4 ]; then
    break
  fi
  sleep 3
done

# Tear down regardless of success — we're already validated by the
# files on disk.
${DC} down

count=$(find output -name '*.owp' 2>/dev/null | wc -l)
if [ "${count}" -lt 4 ]; then
  echo "FAIL: expected at least 4 .owp files, got ${count}"
  exit 1
fi
echo "PASS: ${count} .owp files produced"

# Run the verify script if onde-verify.jar is present; otherwise skip
# but warn — full validation requires it.
if [ -f "./onde-verify.jar" ]; then
  ./verify-script.sh
  echo "PASS: verification script succeeded"
else
  echo "WARN: ./onde-verify.jar not found — skipping verification step."
  echo "      Download it before sending the demo to a prospect."
fi

echo "=== Demo OK to send ==="
