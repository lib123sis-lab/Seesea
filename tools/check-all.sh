#!/usr/bin/env bash
# One-command asset + golden gate for the input method.
# Usage: tools/check-all.sh
# Requires: node, the bundled Python (for verify_t9_schema.py), JDK 17 for gradle.
#
# Exit code 0 only when every gate passes. Run this after touching t9 assets,
# customphrase, descriptor.json, golden data, or candidate ranking.
set -u

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 2

NODE="${NODE:-node}"
PY="${PY:-python3}"
export JAVA_HOME="${JAVA_HOME:?Set JAVA_HOME to JDK 17}"

fail=0
step() {
  local name="$1"; shift
  echo ""
  echo "== $name"
  if "$@"; then
    echo "-- PASS: $name"
  else
    echo "-- FAIL: $name"
    fail=1
  fi
}

command -v "$NODE" >/dev/null 2>&1 || { echo "node not found"; exit 2; }
[ -x "$PY" ] || echo "-- WARN: python not found at $PY (verify_t9_schema will be skipped)"

step "common phrases" "$NODE" tools/check-phrases.mjs

step "ninekey assets" "$NODE" tools/check-ninekey-assets.mjs --check

if [ -x "$PY" ]; then
  step "t9 schema" "$PY" tools/verify_t9_schema.py --root app/src/main/assets
else
  echo "-- SKIP: t9 schema (no python)"
fi

step "ninekey aggregate" "$NODE" tools/check-ninekey-all.mjs

# `english` cannot be aligned on the JVM (no Latin readings), so its golden gate
# lives in node (single runtime model over the full t9-en asset).
step "english golden" "$NODE" tools/eval/english-gate.mjs

echo ""
echo "== golden (CandidateGoldenTest)"
MSYS_NO_PATHCONV=1 ./gradlew.bat --no-daemon --no-build-cache --max-workers=2 -Dkotlin.incremental=false :app:testDebugUnitTest --tests "*CandidateGoldenTest" --offline --console=plain || fail=1

echo ""
if [ "$fail" -eq 0 ]; then
  echo "RESULT: PASS"
else
  echo "RESULT: FAIL"
fi
exit "$fail"
