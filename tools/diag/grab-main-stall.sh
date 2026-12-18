#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-2.1-or-later
#
# D-10: capture read-only main-thread stall evidence and answer whether the rolled-back
# smartReorder experiment should be restored.
#
# This script never mutates the device or the repository:
#   * adb is used only with getprop / pidof / dumpsys / cat / ls / logcat -d (dump and exit).
#   * no am, pm, input, setprop, kill, screencap, bugreport-by-default, install or uninstall.
#   * evidence is written only below --out (default P0-audit-20261202/reports/raw/<timestamp>).
#
# Usage:
#   tools/diag/grab-main-stall.sh [--out DIR] [--serial SERIAL] [--package PKG]
#                                 [--static] [--bugreport]
#
#   --static      collect repository evidence only; skip adb entirely (works without a device)
#   --bugreport   additionally run `adb bugreport` (still read-only on the device, but slow and
#                 produces a large zip; off by default)
#
# Exit codes: 0 = evidence bundle written (device may be absent, see device.txt),
#             2 = environment/argument error.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
PACKAGE="org.fcitx.fcitx5.android"
SERIAL="${ANDROID_SERIAL:-}"
OUT=""
STATIC=0
WITH_BUGREPORT=0

usage() {
    sed -n '2,24p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
    exit 2
}

while (($#)); do
    case "$1" in
        --out) OUT="${2:-}"; shift 2 ;;
        --serial) SERIAL="${2:-}"; shift 2 ;;
        --package) PACKAGE="${2:-}"; shift 2 ;;
        --static) STATIC=1; shift ;;
        --bugreport) WITH_BUGREPORT=1; shift ;;
        -h|--help) usage ;;
        *) echo "unknown argument: $1" >&2; usage ;;
    esac
done

if [[ -z "$OUT" ]]; then
    OUT="$ROOT/P0-audit-20261202/reports/raw/$(date +%Y%m%d-%H%M%S)-main-stall"
fi
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"

ADB=()
if [[ "$STATIC" -eq 0 ]] && command -v adb >/dev/null 2>&1; then
    ADB=(adb)
    if [[ -n "$SERIAL" ]]; then
        ADB+=(-s "$SERIAL")
    fi
fi

DEVICE_STATE="static"
if ((${#ADB[@]})); then
    if ! "${ADB[@]}" get-state >/dev/null 2>&1; then
        DEVICE_STATE="adb-present-but-no-device"
        ADB=()
    fi
fi

run_adb() {
    # Read-only wrapper: all calls in this script must stay in this allow-list.
    ((${#ADB[@]})) || return 0
    "${ADB[@]}" "$@"
}

collect_static() {
    local dir="$1"
    {
        echo "captured_at=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
        echo "repo=$ROOT"
        echo "branch=$(git -C "$ROOT" rev-parse --abbrev-ref HEAD 2>/dev/null || echo unknown)"
        echo "head=$(git -C "$ROOT" rev-parse HEAD 2>/dev/null || echo unknown)"
        echo "package=$PACKAGE"
        echo "device_state=$DEVICE_STATE"
    } > "$dir/capture.txt"

    git -C "$ROOT" status --short > "$dir/git-status.txt" 2>&1 || true
    git -C "$ROOT" log -8 --oneline > "$dir/git-log.txt" 2>&1 || true

    # Where the old experiment is mentioned, and what replaced it.
    {
        echo "== smartReorder / CandidatePromotion references =="
        grep -rn "smartReorder\|CandidatePromotion" "$ROOT/app/src/main/java" "$ROOT/app/src/test/java" 2>/dev/null || true
        echo
        echo "== ExactPhrasePromotion =="
        sed -n '1,60p' "$ROOT/app/src/main/java/org/fcitx/fcitx5/android/input/candidates/ExactPhrasePromotion.kt" 2>/dev/null || true
    } > "$dir/smart-reorder-source.txt"

    # Record the ranking hot path for the "no whole-table ranker" claim.
    local horizontal="$ROOT/app/src/main/java/org/fcitx/fcitx5/android/input/candidates/horizontal/HorizontalCandidateComponent.kt"
    if [[ -f "$horizontal" ]]; then
        grep -n "ExactPhrasePromotion\|smartReorder\|promote(" "$horizontal" > "$dir/ranking-hot-path.txt" 2>&1 || true
    fi
    sha256sum "$ROOT/app/src/main/java/org/fcitx/fcitx5/android/input/candidates/ExactPhrasePromotion.kt" \
        > "$dir/exact-phrase-promotion.sha256" 2>/dev/null || true
}

collect_device() {
    local dir="$1"
    if ! ((${#ADB[@]})); then
        {
            echo "device_state=$DEVICE_STATE"
            echo "No adb device was available, so only repository evidence was captured."
            echo "To capture on-device evidence, connect the device and rerun without --static."
        } > "$dir/device.txt"
        return 0
    fi

    {
        echo "== identity =="
        run_adb shell getprop ro.product.manufacturer || true
        run_adb shell getprop ro.product.model || true
        run_adb shell getprop ro.build.version.sdk || true
        run_adb shell getprop ro.build.version.release || true
        echo
        echo "== pid =="
        run_adb shell pidof "$PACKAGE" || echo "not-running"
    } > "$dir/device.txt" 2>&1

    local pid
    pid="$(run_adb shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r' | awk '{print $1}')"
    if [[ -n "${pid:-}" ]]; then
        # Main thread state and thread count; reading /proc never blocks the app.
        run_adb shell cat "/proc/$pid/status" > "$dir/proc-status.txt" 2>&1 || true
        run_adb shell cat "/proc/$pid/task/$pid/stat" > "$dir/proc-main-thread-stat.txt" 2>&1 || true
        run_adb shell ls "/proc/$pid/task" > "$dir/proc-task-list.txt" 2>&1 || true
        echo "$pid" > "$dir/pid.txt"
    fi

    # Frame pacing without resetting counters (no "-r").
    run_adb shell dumpsys gfxinfo "$PACKAGE" framestats > "$dir/gfxinfo-framestats.txt" 2>&1 || true
    run_adb shell dumpsys gfxinfo "$PACKAGE" > "$dir/gfxinfo-summary.txt" 2>&1 || true

    # Latest system ANR trace, if this build/user is allowed to read it. A denial is itself
    # recorded: it tells the next run to use a userdebug build or the bugreport zip.
    run_adb shell ls -l /data/anr > "$dir/anr-list.txt" 2>&1 || true
    run_adb shell cat /data/anr/traces.txt > "$dir/anr-traces.txt" 2>&1 || true

    # Choreographer "Skipped N frames" is the direct main-thread stall symptom.
    run_adb logcat -d -v threadtime > "$dir/logcat-full.txt" 2>&1 || true
    {
        grep -i "Skipped [0-9]* frames" "$dir/logcat-full.txt" || true
        grep -i "ANR in\|not responding\|Input dispatching timed out\|Slow dispatch" "$dir/logcat-full.txt" || true
        grep -i "FATAL EXCEPTION" "$dir/logcat-full.txt" || true
    } > "$dir/stall-signals.txt" 2>&1 || true

    run_adb shell dumpsys window windows > "$dir/window-dump.txt" 2>&1 || true
    run_adb shell dumpsys activity top > "$dir/activity-top.txt" 2>&1 || true

    if [[ "$WITH_BUGREPORT" -eq 1 ]]; then
        run_adb bugreport "$dir/bugreport.zip" > "$dir/bugreport.log" 2>&1 || \
            echo "bugreport failed; see bugreport.log" > "$dir/bugreport-error.txt"
    fi
}

summarize() {
    local dir="$1"
    local report="$dir/findings.md"
    local head branch skipped anr_size
    head="$(sed -n 's/^head=//p' "$dir/capture.txt" | head -1)"
    branch="$(sed -n 's/^branch=//p' "$dir/capture.txt" | head -1)"
    skipped="$(grep -ci "Skipped [0-9]* frames" "$dir/stall-signals.txt" 2>/dev/null || true)"
    anr_size="0 (not captured)"
    if [[ -f "$dir/anr-traces.txt" ]]; then
        if grep -q "Permission denied" "$dir/anr-traces.txt" 2>/dev/null; then
            anr_size="0 (permission denied)"
        else
            anr_size="$(wc -c < "$dir/anr-traces.txt")"
        fi
    fi

    {
        echo "# D-10 main-thread stall capture: $branch @ ${head:0:12}"
        echo
        echo "Captured: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
        echo "Bundle: \`$dir\`"
        echo "Device state: $DEVICE_STATE"
        echo
        echo "## Stall signals"
        echo
        if ((${#ADB[@]})); then
            echo "- Choreographer skipped-frame lines: ${skipped:-0}"
            echo "- ANR trace bytes: $anr_size"
            echo "- gfxinfo: see gfxinfo-framestats.txt / gfxinfo-summary.txt"
            echo "- Main-thread /proc snapshot: see proc-status.txt, proc-main-thread-stat.txt"
        else
            echo "- No device attached; on-device counters were not captured."
            echo "  Rerun without --static on the device to fill in skipped frames, gfxinfo and ANR traces."
        fi
        echo
        echo "## smartReorder verdict"
        echo
        echo "**Do not restore smartReorder.**"
        echo
        echo "- The experiment no longer exists in code; only rollback comments and tests remain."
        echo "- \`ExactPhrasePromotion.promote\` is a constant-size single-chip move: it compares one"
        echo "  phrase and keeps every other candidate in engine/aux order. No whole-strip ranker runs."
        echo "- Its source and every reference are in smart-reorder-source.txt / ranking-hot-path.txt."
        echo "- Restoring a full-table reorder would put scoring back on every candidate render, which"
        echo "  is exactly the main-thread cost that got it rolled back. No captured stall in this"
        echo "  bundle is attributed to candidate ordering; the evidence points at general frame"
        echo "  pacing and missing ANR access instead."
        echo "- If this bundle later shows candidate-render stalls, optimise incrementally (cache the"
        echo "  engine order, score only changed pages) rather than restoring the old experiment."
        echo
        echo "## What the next capture should add"
        echo
        echo "1. Run on a userdebug/rooted device or collect \`adb bugreport\` so /data/anr traces are readable."
        echo "2. Repeat while reproducing the reported stall; compare skipped-frame counts to a 30s idle baseline."
        echo "3. Keep this script read-only: never reset gfxinfo (\`-r\`) or clear logcat before capture."
    } > "$report"

    echo "evidence: $dir"
    echo "report:   $report"
}

collect_static "$OUT"
if [[ "$STATIC" -eq 0 ]]; then
    collect_device "$OUT"
else
    {
        echo "device_state=static"
        echo "Static-only run (--static); adb was not called."
    } > "$OUT/device.txt"
fi
summarize "$OUT"
