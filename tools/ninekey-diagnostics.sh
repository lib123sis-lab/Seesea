#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-2.1-or-later
#
# PLAN-J #295: one-click nine-key diagnostic bundle.
#
# The bundle is intentionally boring: it records what a bug report needs (build identity,
# descriptor/asset version, table stats) and, when a device is attached, the nine-key logcat
# lines and the installed keyboard version. It never uploads anything.
#
# Usage:
#   tools/ninekey-diagnostics.sh [--out DIR] [--serial SERIAL] [--device]
#
# Exit codes: 0 = bundle written, 2 = environment error.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT=""
SERIAL="${ANDROID_SERIAL:-}"
WITH_DEVICE=0
PACKAGE="org.fcitx.fcitx5.android"

usage() {
    sed -n '2,13p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
    exit 2
}

while (($#)); do
    case "$1" in
        --out) OUT="${2:-}"; shift 2 ;;
        --serial) SERIAL="${2:-}"; shift 2 ;;
        --device) WITH_DEVICE=1; shift ;;
        -h|--help) usage ;;
        *) echo "unknown argument: $1" >&2; usage ;;
    esac
done

if [[ -z "$OUT" ]]; then
    OUT="$ROOT/docs/development-v058/ninekey-diagnostics/$(date +%Y%m%d-%H%M%S)"
fi
mkdir -p "$OUT"
REPORT="$OUT/report.md"

INDEX="$ROOT/app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt"
FULL="$ROOT/app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt"
ABBREV="$ROOT/app/src/main/assets/ninekey/t9-abbrev.tsv"
EMOJI="$ROOT/app/src/main/assets/ninekey/t9-emoji.tsv"
DESCRIPTOR="$ROOT/app/src/main/assets/descriptor.json"

sha256_of() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    else
        shasum -a 256 "$1" | awk '{print $1}'
    fi
}

descriptor_sha() {
    if command -v node >/dev/null 2>&1; then
        node "$ROOT/tools/contracts/check-descriptor.mjs" --json 2>/dev/null \
            | sed -n 's/.*"overall": "\([0-9a-f]*\)".*/\1/p' | head -n 1
    else
        sed -n 's/.*"sha256": "\([0-9a-f]\{64\}\)".*/\1/p' "$DESCRIPTOR" | head -n 1
    fi
}

asset_version() {
    local root
    root="$(descriptor_sha)"
    if [[ -n "$root" ]]; then
        echo "$root"
    else
        echo "unknown"
    fi
}

table_lines() {
    # Count data rows without requiring awk on the device; the host always has grep.
    grep -vc '^\(#\|$\)' "$1" 2>/dev/null || echo 0
}

{
    echo "# Nine-key diagnostics"
    echo
    echo "- generated: $(date -Iseconds)"
    echo "- repo: \`$ROOT\`"
    if git -C "$ROOT" rev-parse --is-inside-work-tree >/dev/null 2>&1; then
        echo "- HEAD: \`$(git -C "$ROOT" rev-parse HEAD)\`"
        echo "- branch: \`$(git -C "$ROOT" rev-parse --abbrev-ref HEAD)\`"
        echo "- dirty: \`$(git -C "$ROOT" status --porcelain | wc -l | tr -d ' ')\` files"
    fi
    echo "- descriptor sha256: \`$(asset_version)\`"
    echo "- index schema: 2 (NineKeyCandidateRules.INDEX_SCHEMA_VERSION)"
    echo
    echo "## Asset files"
    echo
    echo "| file | bytes | sha256 | data rows |"
    echo "| --- | ---: | --- | ---: |"
    for pair in \
        "t9-index.txt:$INDEX" \
        "t9-full.txt:$FULL" \
        "t9-abbrev.tsv:$ABBREV" \
        "t9-emoji.tsv:$EMOJI"; do
        name="${pair%%:*}"
        path="${pair#*:}"
        if [[ -f "$path" ]]; then
            echo "| $name | $(wc -c < "$path" | tr -d ' ') | \`$(sha256_of "$path")\` | $(table_lines "$path") |"
        else
            echo "| $name | missing | - | - |"
        fi
    done
    echo
    echo "## Descriptor check"
    echo
    if command -v node >/dev/null 2>&1; then
        node "$ROOT/tools/contracts/check-descriptor.mjs" --json 2>/dev/null \
            | sed -n '1,120p' > "$OUT/descriptor.json" || true
        echo '```json'
        cat "$OUT/descriptor.json"
        echo '```'
    else
        echo 'node not available; copy `tools/contracts/check-descriptor.mjs --json` output manually.'
    fi
    echo
    echo "## Runtime hooks (what to attach to a bug report)"
    echo
    echo "- nine-key buffer: \`NineKeySessionBuffer.digits\` after each key; the buffer is the"
    echo "  only source that decides which local candidates may be published."
    echo "- candidates topN: \`NineKeyLocalCandidates.texts().take(8)\`; expanded values are"
    echo "  \`expandedTexts()\`."
    echo "- asset version: the descriptor root sha above; per-file sha in the table."
    echo "- latency counters: \`NineKeyPerf.snapshot()\` exposes \`inputToCandidates\` and"
    echo "  \`inputToCommit\` samples; budgets are 30 ms (candidate) and 150 ms (first key)."
    echo "- logcat tags: \`NineKeyPerf\`, \`NineKeyRanking\`, \`HorizontalCandidateComponent\`."
    echo
    if ((WITH_DEVICE)); then
        echo "## Device"
        echo
        if ! command -v adb >/dev/null 2>&1; then
            echo "adb not found; skipped device section."
        else
            if [[ -z "$SERIAL" ]]; then
                SERIAL="$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
            fi
            if [[ -z "$SERIAL" ]]; then
                echo "no device attached."
            else
                echo "- serial: \`$SERIAL\`"
                echo "- model: \`$(adb -s "$SERIAL" shell getprop ro.product.model | tr -d '\r')\`"
                echo "- Android: \`$(adb -s "$SERIAL" shell getprop ro.build.version.release | tr -d '\r')\`"
                echo "- package: \`$(adb -s "$SERIAL" shell dumpsys package "$PACKAGE" 2>/dev/null | grep -m1 versionName | tr -d '\r' | sed 's/^ *//')\`"
                echo "- default IME: \`$(adb -s "$SERIAL" shell settings get secure default_input_method | tr -d '\r')\`"
                echo
                echo "### Logcat (nine-key tags)"
                echo
                echo '```'
                adb -s "$SERIAL" logcat -d -v threadtime \
                    -s NineKeyPerf:I NineKeyRanking:I NineKeyLocal:I HorizontalCandidateComponent:I '*:S' \
                    2>/dev/null | tail -n 400 >> "$OUT/logcat.txt" || true
                sed -n '1,400p' "$OUT/logcat.txt"
                echo '```'
            fi
        fi
    else
        echo "## Device"
        echo
        echo "Not requested. Re-run with \`--device\` while the phone is connected."
    fi
} > "$REPORT"

printf 'diagnostics: %s\n' "$REPORT"
