#!/usr/bin/env bash
# Read-only device evidence collector. Does not install, clear data, change settings or stop processes.
set -eu
ADB=${ADB:-adb}
OUT=${1:-device-evidence}
mkdir -p "$OUT"
"$ADB" devices -l > "$OUT/devices.txt"
"$ADB" shell dumpsys input_method > "$OUT/input-method.txt"
"$ADB" shell dumpsys meminfo org.fcitx.fcitx5.android.debug > "$OUT/meminfo.txt"
"$ADB" shell dumpsys cpuinfo > "$OUT/cpuinfo.txt"
"$ADB" shell dumpsys power > "$OUT/power.txt"
"$ADB" shell dumpsys alarm > "$OUT/alarm.txt"
"$ADB" shell dumpsys batterystats org.fcitx.fcitx5.android.debug > "$OUT/batterystats.txt"
"$ADB" logcat -d -s AdaptiveInputPolicy FcitxInputMethodService HandwritingWindow FcitxDaemon VoiceWindow > "$OUT/timing-log.txt"
