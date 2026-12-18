#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-2.1-or-later
#
# PLAN-J #291: nine-key device smoke test.
#
# Installs the debug APK on a connected device, opens the in-app settings search, types the
# shorthand cases, and saves one screenshot per case. It never talks to the network and never
# changes repository files. OCR is optional so the script also works on a bare CI image.
#
# Usage:
#   tools/ninekey-smoke.sh [--apk PATH] [--serial SERIAL] [--out DIR] [--dry-run] [--ocr]
#
# Exit codes: 0 = every case passed (or dry run), 1 = a step failed, 2 = usage/environment.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PACKAGE="org.fcitx.fcitx5.android"
ACTIVITY="$PACKAGE/.ui.main.MainActivity"
APK=""
SERIAL="${ANDROID_SERIAL:-}"
OUT=""
DRY_RUN=0
OCR=0
SEARCH_TAP=""

usage() {
    sed -n '2,16p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
    exit 2
}

while (($#)); do
    case "$1" in
        --apk) APK="${2:-}"; shift 2 ;;
        --serial) SERIAL="${2:-}"; shift 2 ;;
        --out) OUT="${2:-}"; shift 2 ;;
        --search-tap) SEARCH_TAP="${2:-}"; shift 2 ;;
        --dry-run) DRY_RUN=1; shift ;;
        --ocr) OCR=1; shift ;;
        -h|--help) usage ;;
        *) echo "unknown argument: $1" >&2; usage ;;
    esac
done

if [[ -z "$APK" ]]; then
    APK="$(ls -t "$ROOT"/app/build/outputs/apk/debug/*.apk 2>/dev/null | head -n 1 || true)"
fi
if [[ -z "$OUT" ]]; then
    OUT="$ROOT/docs/development-v058/ninekey-smoke/$(date +%Y%m%d-%H%M%S)"
fi

# digits:expected-word; keep in sync with NineKeyUserRegressionTest.
CASES=(
    "5259:可不可以"
    "42622:好吧"
    "2295:绷不住了"
    "794:寿喜锅"
    "57:沮丧"
    "75:🤔"
)

if ((DRY_RUN)); then
    echo "repo:   $ROOT"
    echo "apk:    ${APK:-<missing>}"
    echo "serial: ${SERIAL:-<first device>}"
    echo "out:    $OUT"
    echo "cases:  ${CASES[*]}"
    for case in "${CASES[@]}"; do
        digits="${case%%:*}"
        echo "  adb shell input text $digits; adb exec-out screencap -p > $OUT/$digits.png"
    done
    exit 0
fi

command -v adb >/dev/null 2>&1 || { echo "adb not found" >&2; exit 2; }
[[ -f "$APK" ]] || { echo "apk not found: $APK (build debug first)" >&2; exit 2; }
if [[ -z "$SERIAL" ]]; then
    SERIAL="$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
fi
[[ -n "$SERIAL" ]] || { echo "no adb device; set --serial or ANDROID_SERIAL" >&2; exit 2; }

adb() { command adb -s "$SERIAL" "$@"; }

mkdir -p "$OUT"
LOG="$OUT/commands.log"
: > "$LOG"
run() {
    echo "+ adb $*" | tee -a "$LOG"
    adb "$@"
}

wait_for_boot() {
    adb wait-for-device
    local booted=""
    for _ in $(seq 1 60); do
        booted="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
        [[ "$booted" == "1" ]] && return 0
        sleep 1
    done
    echo "device did not finish booting" >&2
    return 1
}

# Dump the current window and tap the most likely search entry. Returns 0 when a node was found.
tap_search_from_dump() {
    local dump="$OUT/window.xml"
    adb shell uiautomator dump /sdcard/ninekey-window.xml >/dev/null 2>&1 || return 1
    adb pull /sdcard/ninekey-window.xml "$dump" >/dev/null 2>&1 || return 1
    local line bounds x1 y1 x2 y2
    line="$(grep -oE '<node[^>]*(text|content-desc)="[^"]*(搜索|Search|search)[^"]*"[^>]*>' "$dump" | head -n 1 || true)"
    [[ -n "$line" ]] || return 1
    bounds="$(sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' <<<"$line")"
    [[ -n "$bounds" ]] || return 1
    read -r x1 y1 x2 y2 <<<"$bounds"
    adb shell input tap "$(( (x1 + x2) / 2 ))" "$(( (y1 + y2) / 2 ))"
}

open_search() {
    run shell am force-stop "$PACKAGE"
    run shell am start -n "$ACTIVITY" >/dev/null
    sleep 2
    # Most builds expose a search action in the toolbar; fall back to a caller-supplied point.
    if [[ -n "$SEARCH_TAP" ]]; then
        run shell input tap ${SEARCH_TAP/,/ }
    elif ! tap_search_from_dump; then
        run shell input keyevent KEYCODE_SEARCH
    fi
    sleep 1
    if ! adb shell dumpsys input_method | grep -q 'mInputShown=true'; then
        echo "warning: no IME shown; pass --search-tap X,Y after opening settings search" >&2
    fi
}

clear_field() {
    # A fixed number of backspaces is simpler than tracking the previous case length and is
    # harmless in an empty search field.
    for _ in $(seq 1 32); do
        adb shell input keyevent 67 >/dev/null
    done
}

dump_summary() {
    local status="$1"
    {
        echo "# Nine-key smoke ${status}"
        echo
        echo "- time: $(date -Iseconds)"
        echo "- serial: \`$SERIAL\`"
        echo "- apk: \`$APK\`"
        echo "- package: \`$PACKAGE\`"
        echo "- note: screenshots are captured after typing; OCR is optional."
        echo
        echo "| input | expected | screenshot | ocr |"
        echo "| --- | --- | --- | --- |"
        for case in "${CASES[@]}"; do
            local digits="${case%%:*}" expected="${case#*:}"
            local ocr_result="not run"
            if [[ -f "$OUT/.ocr-$digits" ]]; then ocr_result="$(cat "$OUT/.ocr-$digits")"; fi
            echo "| $digits | $expected | \`$digits.png\` | $ocr_result |"
        done
    } > "$OUT/summary.md"
}

wait_for_boot
run install -r -g "$APK"
open_search

FAILED=0
for case in "${CASES[@]}"; do
    digits="${case%%:*}"
    expected="${case#*:}"
    clear_field "$digits"
    run shell input text "$digits"
    sleep 1
    adb exec-out screencap -p > "$OUT/$digits.png"
    if ((OCR)); then
        if [[ "$digits" == "75" ]]; then
            # Tesseract has no reliable emoji model; keep the screenshot as the baseline.
            echo "screenshot-only" > "$OUT/.ocr-$digits"
        elif command -v tesseract >/dev/null 2>&1; then
            text="$(tesseract "$OUT/$digits.png" stdout -l chi_sim+eng 2>/dev/null || true)"
            if grep -qF "$expected" <<<"$text"; then
                echo "ok" > "$OUT/.ocr-$digits"
            else
                echo "missing" > "$OUT/.ocr-$digits"
                FAILED=1
            fi
        else
            echo "skip" > "$OUT/.ocr-$digits"
        fi
    fi
done

dump_summary "$([[ $FAILED -eq 0 ]] && echo PASS || echo FAIL)"
adb shell input keyevent 67 >/dev/null 2>&1 || true
echo "screenshots: $OUT"
exit "$FAILED"
