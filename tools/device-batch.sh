#!/bin/sh
# 真机批次脚本：设备一插上就跑这一条，把「能自动化的部分」一次做完。
#
# 设计原则（踩过的坑）：
#  1. vivo 上 `connectedDebugAndroidTest` 不可用——它会先卸载主包，再把测试包装不上
#     （INSTALL_FAILED_ABORTED: User rejected permissions）。所以拆成
#     「装主包 → 装 -t 测试包 → am instrument 逐类跑」。
#  2. 真机坐标与缩放在不同机型不同：所有点击坐标集中在下面的 COORD_* 里，
#     换了设备只改这一段，验证方式是对着截图量（screencap 得到设备像素）。
#  3. 性能采样靠应用内 NineKeyPerf —— 它每 32 次发布打一行 `nine-key micros ...`，
#     走 Timber.d，必须先把 shared_prefs 里的 verbose_log 打开（force-stop 后才不会被覆盖）。
#  4. 凡是要人判断的（触感、拖选手感、视觉对比）不进脚本，见 reports/15-DEVICE-BATCH.md。
#
# 用法：
#   sh tools/device-batch.sh [--perf] [--mem] [--instrumented] [--shots] [--all]
#   默认 = --all。产物写到 <workspace>/P0-audit-20261202/evidence/device-<时间戳>/
set -eu

PKG=org.fcitx.fcitx5.android.debug
TEST_PKG=$PKG.test
RUNNER=androidx.test.runner.AndroidJUnitRunner
IME_ID=$PKG/org.fcitx.fcitx5.android.app.FcitxInputMethodService

ROOT=$(git rev-parse --show-toplevel)
SDK=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set ANDROID_HOME}}
ADB="$SDK/platform-tools/adb.exe"
EVIDENCE=${EVIDENCE:-"$ROOT/../P0-audit-20261202/evidence/device-$(date +%Y%m%d-%H%M%S)"}

# —— 设备坐标（1216x2640 / density 2.75，vivo V2419A；换机请重新量）——
COORD_SEARCH_FIELD="600 500"     # 系统设置搜索框（打开键盘用）
COORD_LAYOUT_BTN="457 1790"      # 候选栏上的「九/26」按钮
COORD_KEY_A="105 2152"           # 26 键 a
COORD_KEY_B="721 2366"           # 26 键 b
COORD_KEY_C="475 2366"           # 26 键 c
COORD_SYM_PAGE="75 2510"         # ?123
COORD_SYM_AT="180 2184"          # @

say() { printf '%s\n' "$*" | tee -a "$EVIDENCE/run.log"; }
run() { say "\$ $*"; "$@" >>"$EVIDENCE/run.log" 2>&1 || say "  ← 失败（继续）"; }

need_device() {
    "$ADB" devices | grep -q "device$" || { echo "没连设备，先插线（adb devices 应为 device）" >&2; exit 2; }
}

install_pkgs() {
    say "== 安装"
    run "$ADB" install -r "$ROOT/app/build/outputs/apk/debug/$PKG-0.68-debug.apk"
    run "$ADB" install -r -t "$ROOT/app/build/outputs/apk/androidTest/debug/$PKG-0.68-debug-androidTest.apk"
    run "$ADB" shell ime enable "$IME_ID"
    run "$ADB" shell ime set "$IME_ID"
}

enable_verbose() {
    say "== 打开 verbose 日志（NineKeyPerf 才会打点）"
    run "$ADB" shell am force-stop "$PKG"
    run "$ADB" shell "run-as $PKG sh -c 'mkdir -p shared_prefs && sed -i \"s#</map>#    <boolean name=\\\"verbose_log\\\" value=\\\"true\\\" /></map>#\" shared_prefs/input-tools.xml'"
    run "$ADB" shell "run-as $PKG cat shared_prefs/input-tools.xml"
}

focus_keyboard() {
    run "$ADB" shell am start -a android.settings.SETTINGS
    sleep 3
    run "$ADB" shell input tap $COORD_SEARCH_FIELD
    sleep 4
}

perf_sample() {
    say "== 性能采样（九键/26 键各打一轮）"
    run "$ADB" logcat -c
    # 26 键：abc 循环 35 次，跨过 32 次发布阈值
    i=0
    while [ $i -lt 35 ]; do
        "$ADB" shell input tap $COORD_KEY_A >/dev/null 2>&1
        "$ADB" shell input tap $COORD_KEY_B >/dev/null 2>&1
        "$ADB" shell input tap $COORD_KEY_C >/dev/null 2>&1
        i=$((i + 3))
    done
    sleep 2
    "$ADB" logcat -d >"$EVIDENCE/26key-perf.log" 2>&1 || true
    grep -h "nine-key micros" "$EVIDENCE/26key-perf.log" >"$EVIDENCE/26key-perf.txt" 2>/dev/null || true

    # 九键：切布局后打 9/7
    run "$ADB" shell input tap $COORD_LAYOUT_BTN
    sleep 2
    run "$ADB" logcat -c
    i=0
    while [ $i -lt 21 ]; do
        "$ADB" shell input tap 1040 2152 >/dev/null 2>&1   # W
        "$ADB" shell input tap 400 2152 >/dev/null 2>&1    # P
        i=$((i + 2))
    done
    sleep 2
    "$ADB" logcat -d >"$EVIDENCE/9key-perf.log" 2>&1 || true
    grep -h "nine-key micros" "$EVIDENCE/9key-perf.log" >"$EVIDENCE/9key-perf.txt" 2>/dev/null || true

    say "  26 键样本 $(wc -l <"$EVIDENCE/26key-perf.txt" 2>/dev/null || echo 0) 行 / 9 键样本 $(wc -l <"$EVIDENCE/9key-perf.txt" 2>/dev/null || echo 0) 行"
}

mem_sample() {
    say "== 内存：50 次切布局前后 PSS"
    "$ADB" shell dumpsys meminfo "$PKG" | grep -E "TOTAL PSS|TOTAL:" | head -2 >"$EVIDENCE/mem-before.txt" 2>&1 || true
    "$ADB" shell am force-stop "$PKG"
    focus_keyboard
    i=0
    while [ $i -lt 50 ]; do
        "$ADB" shell input tap $COORD_LAYOUT_BTN >/dev/null 2>&1
        sleep 0.2
        i=$((i + 1))
    done
    sleep 3
    "$ADB" shell dumpsys meminfo "$PKG" | grep -E "TOTAL PSS|TOTAL:" | head -2 >"$EVIDENCE/mem-after.txt" 2>&1 || true
    say "  before: $(tr '\n' ' ' <"$EVIDENCE/mem-before.txt" 2>/dev/null)"
    say "  after : $(tr '\n' ' ' <"$EVIDENCE/mem-after.txt" 2>/dev/null)"
}

instrumented() {
    say "== instrumented（逐类 am instrument，vivo 上不能用 connected 任务）"
    for cls in \
        org.fcitx.fcitx5.android.input.keyboard.BackspaceCancelInstrumentedTest \
        org.fcitx.fcitx5.android.input.keyboard.SpaceSwipeInstrumentedTest \
        org.fcitx.fcitx5.android.input.keyboard.KeyboardTypographyInstrumentedTest \
        org.fcitx.fcitx5.android.input.toolbar.ToolbarOrderInstrumentedTest \
        org.fcitx.fcitx5.android.input.toolbar.ToolbarManagerOpeningTest
    do
        say "  -- $cls"
        "$ADB" shell am instrument -w -r -e class "$cls" "$TEST_PKG/$RUNNER" 2>&1 \
            | tee -a "$EVIDENCE/instrumented.log" | grep -E "^OK|Tests run|FAIL" || true
        sleep 1
    done
}

shots() {
    say "== 截图（人工复核用）"
    for spec in "email-chips:600 500" "side-column:1040 2152" "preedit:105 2152"; do
        name=${spec%%:*}
        "$ADB" shell screencap -p "/sdcard/$name.png" >/dev/null 2>&1 || true
        "$ADB" pull "/sdcard/$name.png" "$EVIDENCE/$name.png" >/dev/null 2>&1 || true
    done
    say "  截图在 $EVIDENCE"
}

summarize() {
    {
        echo "# 真机批次结果 $(date '+%F %T')"
        echo
        echo "设备：$("$ADB" shell getprop ro.product.model 2>/dev/null | tr -d '\r')"
        echo "HEAD：$(git -C "$ROOT" rev-parse --short HEAD)"
        echo
        echo "## 性能（原始行在 26key-perf.txt / 9key-perf.txt）"
        for f in 26key-perf.txt 9key-perf.txt; do
            [ -s "$EVIDENCE/$f" ] && { echo '```'; tail -3 "$EVIDENCE/$f"; echo '```'; }
        done
        echo "## 内存"
        echo "- before: $(cat "$EVIDENCE/mem-before.txt" 2>/dev/null | tr '\n' ' ')"
        echo "- after : $(cat "$EVIDENCE/mem-after.txt" 2>/dev/null | tr '\n' ' ')"
        echo "## instrumented"
        grep -E "^OK|Tests run|FAIL" "$EVIDENCE/instrumented.log" 2>/dev/null | tail -10
        echo
        echo "## 仍需人工判断（不在此脚本内）"
        echo "- 触感/音效是否跟手、长按符号气泡拖选手感、深色/省电切换观感、模糊音主观命中"
    } >"$EVIDENCE/SUMMARY.md"
    say "报告：$EVIDENCE/SUMMARY.md"
}

mkdir -p "$EVIDENCE"
: >"$EVIDENCE/run.log"
need_device

do_all=0; do_perf=0; do_mem=0; do_instr=0; do_shots=0
[ $# -eq 0 ] && do_all=1
for a in "$@"; do
    case "$a" in
        --all) do_all=1 ;; --perf) do_perf=1 ;; --mem) do_mem=1 ;;
        --instrumented) do_instr=1 ;; --shots) do_shots=1 ;;
        *) echo "未知参数 $a" >&2; exit 2 ;;
    esac
done
[ $do_all -eq 1 ] && { do_perf=1; do_mem=1; do_instr=1; do_shots=1; }

install_pkgs
enable_verbose
focus_keyboard
[ $do_instr -eq 1 ] && instrumented
[ $do_perf -eq 1 ] && perf_sample
[ $do_mem -eq 1 ] && mem_sample
[ $do_shots -eq 1 ] && shots
summarize
