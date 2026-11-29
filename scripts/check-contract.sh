#!/usr/bin/env bash
# Fail when contract/ differs from a ghuri-ai checkout's widget/test/fixtures/ (a server or widget change the port
# has not followed yet). Fix with scripts/update-contract.sh, then make the Kotlin tests pass again.
#
#   scripts/check-contract.sh /path/to/ghuri-ai      # or: GHURI_AI_DIR=/path/to/ghuri-ai scripts/check-contract.sh
set -euo pipefail

SRC_ROOT="${1:-${GHURI_AI_DIR:-}}"
if [[ -z "$SRC_ROOT" ]]; then
  echo "usage: $0 <ghuri-ai checkout> (or set GHURI_AI_DIR)" >&2
  exit 2
fi
FIXTURES="$SRC_ROOT/widget/test/fixtures"
if [[ ! -d "$FIXTURES" ]]; then
  echo "$FIXTURES not found" >&2
  exit 2
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/contract"

# Compare the same set of files update-contract.sh copies; SOURCE and README.md are this repo's own.
status=0
diff -r -q \
  -x SOURCE -x README.md \
  -x '*.ts' -x '*.tsx' \
  "$FIXTURES" "$DEST" || status=$?

recorded="$(sed -n 's/^commit: //p' "$DEST/SOURCE" 2>/dev/null || true)"
current="$(git -C "$SRC_ROOT" rev-parse HEAD 2>/dev/null || echo unknown)"
if [[ $status -ne 0 ]]; then
  echo >&2
  echo "contract/ is out of date: it was copied from ghuri-ai $recorded, the checkout is at $current." >&2
  echo "Run scripts/update-contract.sh <ghuri-ai checkout>, then follow the change in the Kotlin port." >&2
  exit 1
fi
echo "contract/ matches ghuri-ai widget/test/fixtures at $current (copied from $recorded)."
