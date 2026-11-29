#!/usr/bin/env bash
# Runs a command up to three times, 30 and 90 seconds apart. For CI steps that download from Maven Central, which
# sometimes answers 429 (Robolectric fetches its Android jars on the first test run). Fails if every try fails.
set -uo pipefail
delays=(30 90)
for attempt in 1 2 3; do
  "$@" && exit 0
  status=$?
  if [ "$attempt" -lt 3 ]; then
    wait=${delays[$((attempt - 1))]}
    echo "::warning::Attempt $attempt failed (exit $status); trying again in ${wait}s"
    sleep "$wait"
  fi
done
exit "$status"
