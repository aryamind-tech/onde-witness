#!/bin/bash
# Copyright (c) 2026 The Onde Authors.
# Licensed under the Apache License, Version 2.0 (this script wraps the
# Apache-licensed onde-verify CLI; the wrapper itself is permissively
# licensed).
#
# Verifies every .owp file under ./output/. Exit status is the number of
# files that failed verification.
set -uo pipefail

VERIFY_JAR="${VERIFY_JAR:-./onde-verify.jar}"

if [ ! -f "${VERIFY_JAR}" ]; then
  cat <<MSG
onde-verify.jar not found at ${VERIFY_JAR}.
Download the latest release with:

  curl -L -o onde-verify.jar \\
    https://github.com/aryamind-tech/onde-verify/releases/download/v0.1.0/onde-verify-cli.jar

Or set VERIFY_JAR=/path/to/onde-verify-cli.jar and re-run.
MSG
  exit 1
fi

PASS=0
FAIL=0
shopt -s nullglob globstar
for owp in output/**/*.owp; do
  echo "Verifying ${owp}..."
  if java -jar "${VERIFY_JAR}" "${owp}"; then
    PASS=$((PASS + 1))
  else
    FAIL=$((FAIL + 1))
  fi
  echo
done

echo "==================================="
echo "Verified: ${PASS}"
echo "Failed:   ${FAIL}"
echo "==================================="
exit "${FAIL}"
