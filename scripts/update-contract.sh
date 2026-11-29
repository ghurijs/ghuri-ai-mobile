#!/usr/bin/env bash
# Copy Ghuri AI's widget contract (widget/test/fixtures/: recorded streams and JSON, answers.json, expected/*.state.json,
# labels.json) into contract/, and record the ghuri-ai commit it came from in contract/SOURCE.
#
#   scripts/update-contract.sh /path/to/ghuri-ai      # or: GHURI_AI_DIR=/path/to/ghuri-ai scripts/update-contract.sh
#
# Copy from ghuri-ai's master. Look at the diff before committing: the files are public here.
set -euo pipefail

SRC_ROOT="${1:-${GHURI_AI_DIR:-}}"
if [[ -z "$SRC_ROOT" ]]; then
  echo "usage: $0 <ghuri-ai checkout> (or set GHURI_AI_DIR)" >&2
  exit 2
fi
FIXTURES="$SRC_ROOT/widget/test/fixtures"
if [[ ! -d "$FIXTURES/expected" || ! -f "$FIXTURES/labels.json" ]]; then
  echo "$FIXTURES does not hold the contract (expected/ and labels.json)" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/contract"

COMMIT="$(git -C "$SRC_ROOT" rev-parse HEAD)"
if [[ -n "$(git -C "$SRC_ROOT" status --porcelain -- widget/test/fixtures)" ]]; then
  echo "warning: $FIXTURES has uncommitted changes; the copy will not match commit $COMMIT" >&2
fi

# Replace the copy entirely, so a fixture removed upstream is removed here too.
find "$DEST" -mindepth 1 ! -name README.md -delete 2>/dev/null || true
mkdir -p "$DEST/expected"
cp "$FIXTURES"/*.sse "$FIXTURES"/*.json "$DEST/"
cp "$FIXTURES"/expected/*.state.json "$DEST/expected/"

{
  echo "repository: ghurijs/ghuri-ai"
  echo "path: widget/test/fixtures"
  echo "commit: $COMMIT"
} > "$DEST/SOURCE"

echo "Copied the contract from ghuri-ai $COMMIT into contract/."
