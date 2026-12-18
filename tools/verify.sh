#!/usr/bin/env bash
# 统一的验证入口（V2）。
#
# 一次调用把「能不能交付」这件事的全部证据跑出来，并把结果写成一份可归档、
# 可复核的 Markdown 报告。任何一项失败都以非 0 退出。
#
# 用法：
#   tools/verify.sh                    # 默认 = --static --unit
#   tools/verify.sh --all              # static + unit + golden + apk
#   tools/verify.sh --static           # 只跑静态检查（不需要 Gradle，秒级）
#   tools/verify.sh --static --strict  # 同上，但「缺同名 *Test.kt」直接失败
#   tools/verify.sh --unit             # 只跑单元测试
#   tools/verify.sh --golden           # 金线测试 + word/phrase/ninekey/english 四个数字
#   tools/verify.sh --apk              # 构建 debug APK 并记录体积/SHA-256/HEAD/提交数
#   V058_ANDROID_SERIAL=设备序列号 tools/verify.sh --device-class CLASS[,CLASS]
#   V058_ANDROID_SERIAL=设备序列号 tools/verify.sh --device-all  # 显式全量，仅隔离设备
#     覆盖安装 debug APK 和测试 APK；不指定类或 --device-all 时拒绝执行。可用 V058_ADB 指定 ADB。
#   tools/verify.sh --out DIR          # 报告输出目录（默认 reports/verify）
#
# V2 相对 V1 的变化：
#   * --golden 不再只是跑 tools/check-all.sh：它跑金线测试类（CandidateGoldenTest /
#     NineKeyGoldenCasesTest / GoldenScoringTest），解析 test-results 的 XML，把
#     word/phrase/ninekey/english 的 rows/evaluated/top1/top3 写进报告。解析不到就
#     明确写「未找到数字」并判失败，绝不拿 0 充数。
#   * --apk 记录完整 SHA-256（V1 只截前 16 位）、HEAD 与提交数。
#   * --static 的「改动类必须有测试」改为「必须有同名 *Test.kt」，默认 WARN，
#     --strict 时才失败。
#   * 报告新增「复现命令」一节：本次真正执行过的命令原文，按执行顺序列出。
#   * 不调用 `gradlew --stop`（并行车道约定：不许杀别人的 daemon）。
#
# 约定：
#   * 本仓库在本机用 `sh gradlew`，`./gradlew` 会 exit 126。
#   * Gradle 需要 JDK 17：优先用环境里的 JAVA_HOME，否则找与本车道同级的 toolchain。
#   * 不修改任何源代码，只读 + 构建。

set -u

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 2

DO_STATIC=0
DO_UNIT=0
DO_GOLDEN=0
DO_APK=0
DO_DEVICE=0
DEVICE_CLASS=""
DEVICE_ALL=0
STRICT=0
OUT_DIR="reports/verify"
ENTRY_ARGS="$*"
BT='`'  # 反引号本身；本 shell 的双引号里写 \` 会把反斜杠留在输出中，报告统一用 $BT 拼

while [ $# -gt 0 ]; do
  case "$1" in
    --static) DO_STATIC=1 ;;
    --unit)   DO_UNIT=1 ;;
    --golden) DO_GOLDEN=1 ;;
    --apk)    DO_APK=1 ;;
    --device) DO_DEVICE=1 ;;
    --device-all) DO_DEVICE=1; DEVICE_ALL=1 ;;
    --device-class)
      [ $# -ge 2 ] || { echo "--device-class 需要 Java 类名" >&2; exit 2; }
      case "$2" in
        ''|*[!A-Za-z0-9._,$]*) echo "无效的仪器测试类名" >&2; exit 2 ;;
      esac
      DEVICE_CLASS="$2"; DO_DEVICE=1; shift ;;
    --all)    DO_STATIC=1; DO_UNIT=1; DO_GOLDEN=1; DO_APK=1 ;;
    --strict) STRICT=1 ;;
    --out)
      [ $# -ge 2 ] || { echo "--out 需要一个目录参数" >&2; exit 2; }
      OUT_DIR="$2"; shift ;;
    --out=*) OUT_DIR="${1#--out=}" ;;
    -h|--help) sed -n '2,/^set -u$/p' "$0"; exit 0 ;;
    *) echo "unknown arg: $1" >&2; exit 2 ;;
  esac
  shift
done

if [ "$DO_STATIC$DO_UNIT$DO_GOLDEN$DO_APK$DO_DEVICE" = "00000" ]; then
  DO_STATIC=1
  DO_UNIT=1
fi

# JDK 17：环境有就用环境的，否则找与本车道同级的 toolchain（并行车道布局）。
if [ -z "${JAVA_HOME:-}" ]; then
  for cand in "$ROOT/../toolchain/jdk/jdk-17"* "$ROOT/../../toolchain/jdk/jdk-17"*; do
    case "$cand" in *'*'*) continue ;; esac
    if [ -x "$cand/bin/java" ] || [ -x "$cand/bin/java.exe" ]; then
      JAVA_HOME="$(cd "$cand" && pwd)"
      export JAVA_HOME
      break
    fi
  done
fi

STAMP="$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT_DIR"
REPORT="$OUT_DIR/verify-$STAMP.md"
LOG="$OUT_DIR/verify-$STAMP.log"
RESULTS_DIR="app/build/test-results/testDebugUnitTest"
START_TS="$(date +%s)"
TOTAL_FAIL=0
WARN_COUNT=0
declare -a ROWS=()
declare -a RUN_CMDS=()
declare -a GOLDEN_ROWS=()
declare -a APK_FACTS=()

say() { echo "$*" | tee -a "$LOG"; }
now() { date +%s; }
add_cmd() { RUN_CMDS+=("$1"); }

record() { # 名称 结果 详情 [耗时秒]
  ROWS+=("| $1 | $2 | $3 | ${4:-0}s |")
  [ "$2" = "WARN" ] && WARN_COUNT=$((WARN_COUNT + 1))
  if [ "$2" != "PASS" ] && [ "$2" != "SKIP" ] && [ "$2" != "WARN" ]; then
    TOTAL_FAIL=1
  fi
}

# 本次实际执行过的命令，按顺序进入报告的「复现命令」一节。
add_cmd "$0${ENTRY_ARGS:+ $ENTRY_ARGS}"

HEAD_FULL="$(git rev-parse HEAD 2>/dev/null || echo unknown)"
HEAD_SHA="$(git rev-parse --short HEAD 2>/dev/null || echo unknown)"
BRANCH="$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo unknown)"
COMMITS="$(git rev-list --count HEAD 2>/dev/null || echo unknown)"
DIRTY="$(git status --porcelain 2>/dev/null | grep -c . || true)"
add_cmd "git rev-parse HEAD"
add_cmd "git rev-list --count HEAD"
[ -n "${JAVA_HOME:-}" ] && add_cmd "export JAVA_HOME='$JAVA_HOME'"

say "# verify @ $STAMP"
say "branch=$BRANCH head=$HEAD_SHA commits=$COMMITS dirty_files=$DIRTY"
say "repo=$ROOT"
[ -n "${JAVA_HOME:-}" ] && say "java_home=$JAVA_HOME"

run_gradle() { # 透传参数给 gradlew，并把命令原文记进复现清单
  local shown="sh gradlew" arg
  for arg in "$@"; do
    case "$arg" in
      *'*'*) shown="$shown '$arg'" ;;
      *) shown="$shown $arg" ;;
    esac
  done
  add_cmd "$shown"
  sh gradlew "$@"
}

# 本次改动/新增的 Kotlin 主源码（最近一次提交 + 未提交改动 + 未跟踪新文件）。
changed_kotlin() {
  {
    git diff --name-only HEAD~1 2>/dev/null || true
    git diff --name-only HEAD 2>/dev/null || true
    git status --porcelain 2>/dev/null | sed -n 's/^?? //p' || true
  } | grep -E '^app/src/main/java/.*\.kt$' | sort -u
}

# ---------------------------------------------------------------- static
run_static() {
  local t0 t1 dur
  t0="$(now)"
  say ""
  say "== static"
  local bad=0

  add_cmd "git diff --name-only HEAD~1 2>/dev/null"
  add_cmd "git diff --name-only HEAD 2>/dev/null"
  add_cmd "git status --porcelain 2>/dev/null | sed -n 's/^?? //p'"
  add_cmd "git ls-files 'app/src/main/java/**/*.kt'"

  # 1. 与 CI 共用 Kotlin/Java 主源码行数门禁。
  add_cmd "node tools/ci/check_conventions.mjs --line-budget-only"
  if node tools/ci/check_conventions.mjs --line-budget-only; then
    record "单文件 ≤800 行" "PASS" "含存量文件行数上限" "0"
  else
    record "单文件 ≤800 行" "FAIL" "见日志" "0"
    bad=1
  fi

  # 2. 主源码里禁止调试残留（Timber 的 Log.println 是分级日志实现，不算）。
  add_cmd "grep -rn --include='*.kt' -E '(^|[^.[:alnum:]_])(println|printStackTrace)\\(' app/src/main/java | grep -v 'Log\\.println'"
  local leftover
  leftover=$(grep -rn --include='*.kt' -E '(^|[^.[:alnum:]_])(println|printStackTrace)\(' app/src/main/java 2>/dev/null | grep -v 'Log\.println' | head -5)
  if [ -n "$leftover" ]; then
    say "FAIL debug leftovers:"
    say "$leftover"
    record "无 println/printStackTrace" "FAIL" "见日志" "0"
    bad=1
  else
    record "无 println/printStackTrace" "PASS" "-" "0"
  fi

  # 3. TODO/FIXME 无跟踪（只统计数量，>20 视为失控）。
  add_cmd "grep -rn --include='*.kt' -E '\\b(TODO|FIXME)\\b' app/src/main/java | wc -l"
  local todos
  todos=$(grep -rn --include='*.kt' -E '\b(TODO|FIXME)\b' app/src/main/java 2>/dev/null | wc -l | tr -d ' ')
  if [ "${todos:-0}" -gt 20 ]; then
    record "TODO/FIXME ≤20" "FAIL" "当前 $todos" "0"
    bad=1
  else
    record "TODO/FIXME ≤20" "PASS" "当前 ${todos:-0}" "0"
  fi

  # 4. 新增/修改的 Kotlin 文件必须有同名 *Test.kt。
  #    这是 V2 把 V1 的「测试里出现过 class <Base>」收紧的结果：同名文件才算数；
  #    只在别的测试里被引用到的（间接覆盖）仍算缺失，但详情里会标出来。
  #    默认 WARN（不阻塞），--strict 时 FAIL。
  add_cmd "find app/src/test app/src/androidTest -name '<Base>Test.kt'"
  local missing="" indirect="" base n_changed
  n_changed="$(changed_kotlin | grep -c . || true)"
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    [ -f "$f" ] || continue
    base="$(basename "$f" .kt)"
    if find app/src/test app/src/androidTest -name "${base}Test.kt" -print -quit 2>/dev/null | grep -q .; then
      continue
    fi
    if grep -rq --include='*.kt' -E "class[[:space:]]+${base}([[:space:]]|\{|$)" app/src/test app/src/androidTest 2>/dev/null; then
      indirect="$indirect $base"
    else
      missing="$missing $base"
    fi
  done <<EOF
$(changed_kotlin)
EOF
  if [ -z "$missing" ] && [ -z "$indirect" ]; then
    record "改动类有同名 *Test.kt" "PASS" "改动 ${n_changed} 个文件，均有同名测试" "0"
  else
    local detail="缺同名 *Test.kt:$missing"
    [ -n "$indirect" ] && detail="$detail（仅间接覆盖:$indirect）"
    if [ "$STRICT" = 1 ]; then
      record "改动类有同名 *Test.kt" "FAIL" "$detail（--strict）" "0"
      bad=1
    else
      record "改动类有同名 *Test.kt" "WARN" "$detail；加 --strict 即失败" "0"
    fi
  fi

  # 5. 文案 key 完整（F4）：values/strings.xml 为基准对比 values-*，缺 key 或多 key 都算问题。
  #    豁免写在 tools/verify/strings-allow.txt（key 或 values-xx:key），豁免项只提示不判失败。
  add_cmd "node tools/strings-check.mjs"
  local slog="$OUT_DIR/verify-$STAMP.strings.log"
  node tools/strings-check.mjs >"$slog" 2>&1
  local scode=$?
  tail -3 "$slog" | tee -a "$LOG"
  if [ "$scode" = 0 ]; then
    record "文案 key 完整（values/*）" "PASS" "无未豁免的缺失/多余 key" "0"
  else
    local sdetail
    sdetail="$(grep -E '^(FAIL|   [-+])' "$slog" | head -8 | tr '\n' ' ')"
    record "文案 key 完整（values/*）" "FAIL" "${sdetail:-node exit=$scode}（详见 ${slog##*/}）" "0"
    bad=1
  fi

  t1="$(now)"
  dur=$((t1 - t0))
  [ "$bad" = "0" ] && say "-- PASS: static (${dur}s)" || say "-- FAIL: static (${dur}s)"
}

# ---------------------------------------------------------------- unit
run_unit() {
  local t0 t1 dur
  t0="$(now)"
  say ""
  say "== unit"
  local ulog="$OUT_DIR/verify-$STAMP.unit.log"
  run_gradle :app:testDebugUnitTest --offline --continue --no-daemon >"$ulog" 2>&1
  local code=$?
  t1="$(now)"
  dur=$((t1 - t0))
  tail -20 "$ulog" | tee -a "$LOG"
  local build_line totals
  build_line="$(grep -E 'BUILD (SUCCESSFUL|FAILED)' "$ulog" | tail -1)"
  add_cmd "node tools/verify/count-tests.mjs $RESULTS_DIR"
  totals="$(node tools/verify/count-tests.mjs "$RESULTS_DIR" 2>/dev/null)"
  say "unit: ${build_line:-无 BUILD 行}  ${totals:-无统计}"
  if [ "$code" = 0 ] && printf '%s' "$build_line" | grep -q 'BUILD SUCCESSFUL'; then
    record "单元测试" "PASS" "${totals:-无统计}" "$dur"
  else
    record "单元测试" "FAIL" "${build_line:-gradle exit=$code}（详见 ${ulog##*/}）" "$dur"
  fi
}

# ---------------------------------------------------------------- golden
run_golden() {
  local t0 t1 dur
  t0="$(now)"
  say ""
  say "== golden"
  local glog="$OUT_DIR/verify-$STAMP.golden.log"
  local elog="$OUT_DIR/verify-$STAMP.english.log"

  if ! command -v node >/dev/null 2>&1; then
    record "金线测试" "FAIL" "node 不可用，无法解析金线数字" "0"
    return
  fi

  # 只认本次运行产生的 XML：先清掉旧结果，避免拿上一次的数字冒充。
  rm -f "$RESULTS_DIR"/TEST-*.xml 2>/dev/null || true

  run_gradle :app:testDebugUnitTest \
    --tests '*CandidateGoldenTest' \
    --tests '*NineKeyGoldenCasesTest' \
    --tests '*GoldenScoringTest' \
    --offline --continue --no-daemon >"$glog" 2>&1
  local code=$?
  local build_line
  build_line="$(grep -E 'BUILD (SUCCESSFUL|FAILED)' "$glog" | tail -1)"
  grep -E 'golden category=|FAILED|tests completed' "$glog" | tail -25 | tee -a "$LOG"

  add_cmd "node tools/verify/count-tests.mjs $RESULTS_DIR --match CandidateGoldenTest,NineKeyGoldenCasesTest,GoldenScoringTest"
  local gcounts
  gcounts="$(node tools/verify/count-tests.mjs "$RESULTS_DIR" --match CandidateGoldenTest,NineKeyGoldenCasesTest,GoldenScoringTest 2>/dev/null)"

  add_cmd "node tools/verify/parse-golden.mjs $RESULTS_DIR word phrase ninekey english"
  local parsed
  parsed="$(node tools/verify/parse-golden.mjs "$RESULTS_DIR" word phrase ninekey english 2>&1)"

  # JVM 侧：word / phrase / ninekey（以及非 0 的 english，正常不会出现）。
  local seen=" " found_jvm_english=0 tag cat rows ev top1 top3 file
  while IFS=$'\t' read -r tag cat rows ev top1 top3 file; do
    [ "$tag" = "OK" ] || continue
    case "$cat" in word|phrase|ninekey|english) ;; *) continue ;; esac
    if [ "$cat" = "english" ] && [ "${ev:-0}" = "0" ]; then
      continue # fixture 没有拉丁读音，英文交给 node 门禁
    fi
    GOLDEN_ROWS+=("| $cat | $rows | $ev | $top1 | $top3 | JVM $BT$file$BT | PASS |")
    seen="$seen$cat "
    [ "$cat" = "english" ] && found_jvm_english=1
  done <<EOF
$parsed
EOF

  # english：JVM 侧 evaluated=0，数字取 node 门禁的 gate[english]。
  if [ "$found_jvm_english" = 0 ]; then
    add_cmd "node tools/eval/english-gate.mjs"
    node tools/eval/english-gate.mjs >"$elog" 2>&1
    local ecode=$? eline erows etop1 etop3 estatus
    eline="$(grep -E 'gate\[english' "$elog" | head -1)"
    if [ -n "$eline" ]; then
      erows="$(printf '%s\n' "$eline" | sed -E 's/.*rows=([0-9]+).*/\1/')"
      etop1="$(printf '%s\n' "$eline" | sed -E 's/.*top1=([0-9.]+).*/\1/')"
      etop3="$(printf '%s\n' "$eline" | sed -E 's/.*top3=([0-9.]+).*/\1/')"
      estatus="PASS"
      [ "$ecode" = 0 ] || estatus="FAIL"
      GOLDEN_ROWS+=("| english | $erows | $erows | $etop1 | $etop3 | node ${BT}tools/eval/english-gate.mjs$BT | $estatus |")
      seen="$seen english "
      say "english(node): rows=$erows top1=$etop1 top3=$etop3 exit=$ecode"
    else
      GOLDEN_ROWS+=("| english | — | — | 未找到数字 | — | JVM evaluated=0；node 门禁未产出 gate[english] | FAIL |")
      say "golden: 未找到数字: english（english-gate.mjs exit=$ecode，详见 ${elog##*/}）"
    fi
  fi

  # 四类里还缺的，明确写「未找到数字」。
  local missing_cat="" c
  for c in word phrase ninekey english; do
    case "$seen" in *" $c "*) continue ;; esac
    GOLDEN_ROWS+=("| $c | — | — | 未找到数字 | — | $BT$RESULTS_DIR$BT 无该类别的 ${BT}golden category=$BT 行 | FAIL |")
    missing_cat="$missing_cat $c"
    say "golden: 未找到数字: $c"
  done

  t1="$(now)"
  dur=$((t1 - t0))
  local bad_rows=0 row
  if [ ${#GOLDEN_ROWS[@]} -gt 0 ]; then
    for row in "${GOLDEN_ROWS[@]}"; do
      case "$row" in *"| FAIL |") bad_rows=1 ;; esac
    done
  else
    bad_rows=1
  fi
  if [ "$code" = 0 ] && [ "$bad_rows" = 0 ]; then
    record "金线测试（3 类 + english）" "PASS" "${gcounts:-无统计}；四类数字齐全" "$dur"
  else
    local why=""
    [ "$code" != 0 ] && why="${build_line:-gradle exit=$code}"
    [ "$bad_rows" != 0 ] && why="$why 未找到数字:$missing_cat"
    record "金线测试（3 类 + english）" "FAIL" "$(printf '%s' "$why" | sed 's/^ //')" "$dur"
  fi
}

# ---------------------------------------------------------------- apk
run_apk() {
  local t0 t1 dur
  t0="$(now)"
  say ""
  say "== apk"
  local alog="$OUT_DIR/verify-$STAMP.apk.log"
  run_gradle :app:assembleDebug --offline --no-daemon >"$alog" 2>&1
  local code=$?
  t1="$(now)"
  dur=$((t1 - t0))
  tail -8 "$alog" | tee -a "$LOG"

  local apk
  apk="$(ls -1t app/build/outputs/apk/debug/*.apk 2>/dev/null | head -1)"
  if [ "$code" != 0 ] || [ -z "$apk" ]; then
    record "debug APK" "FAIL" "assembleDebug exit=$code 或没有产物（详见 ${alog##*/}）" "$dur"
    return
  fi

  add_cmd "wc -c <\"$apk\""
  add_cmd "sha256sum \"$apk\""
  add_cmd "git rev-parse HEAD"
  add_cmd "git rev-list --count HEAD"
  local bytes sha mb
  bytes="$(wc -c <"$apk" | tr -d ' ')"
  sha="$(sha256sum "$apk" | awk '{print $1}')"
  mb="$(awk -v b="$bytes" 'BEGIN{printf "%.2f", b/1048576}')"

  APK_FACTS+=("- 路径：$BT$apk$BT")
  APK_FACTS+=("- 字节数：$bytes（${mb} MiB）")
  APK_FACTS+=("- SHA-256：$BT$sha$BT")
  APK_FACTS+=("- git HEAD：$BT$HEAD_FULL$BT")
  APK_FACTS+=("- 提交数：$COMMITS")
  APK_FACTS+=("- 构建耗时：${dur}s")

  say "apk=$apk bytes=$bytes sha256=$sha head=$HEAD_FULL commits=$COMMITS"
  record "debug APK" "PASS" "$(basename "$apk") ${bytes}B sha256=${sha:0:16}…（全文见「APK 产物」）" "$dur"
}

# ---------------------------------------------------------------- Android instrumentation
run_device() {
  local t0 log_build log_device adb_tool serial test_report app_apk test_apk application_id result result_status result_detail
  t0="$(now)"
  log_build="$OUT_DIR/verify-$STAMP.device-build.log"
  log_device="$OUT_DIR/verify-$STAMP.device.log"
  if [ -z "$DEVICE_CLASS" ] && [ "$DEVICE_ALL" != 1 ]; then
    record "Android 仪器测试" "FAIL" "指定 --device-class；隔离设备全量运行需显式 --device-all"
    return
  fi
  if [ -n "$DEVICE_CLASS" ] && [ "$DEVICE_ALL" = 1 ]; then
    record "Android 仪器测试" "FAIL" "--device-class 与 --device-all 不能同时使用"
    return
  fi
  serial="${V058_ANDROID_SERIAL:-}"
  if [ -z "$serial" ]; then
    record "Android 仪器测试" "FAIL" "请通过 V058_ANDROID_SERIAL 指定已授权设备"
    return
  fi
  adb_tool="${V058_ADB:-adb}"
  if [ "$adb_tool" = adb ] && ! command -v adb >/dev/null 2>&1; then
    for adb_tool in "$ROOT/../android-sdk/platform-tools/adb.exe" "$ROOT/../android-sdk/platform-tools/adb"; do
      [ -x "$adb_tool" ] && break
    done
  fi
  if [ "$("$adb_tool" -s "$serial" get-state 2>/dev/null | tr -d '\r')" != device ]; then
    record "Android 仪器测试" "FAIL" "指定设备未连接或未授权"
    return
  fi
  if ! run_gradle :app:assembleDebug :app:assembleDebugAndroidTest --offline --no-daemon >"$log_build" 2>&1; then
    record "Android 仪器测试" "FAIL" "APK 构建失败（详见 ${log_build##*/}）" "$(( $(now) - t0 ))"
    return
  fi
  local main_dir=app/build/outputs/apk/debug test_dir=app/build/outputs/apk/androidTest/debug
  app_apk="$(node -e 'const o = require(process.argv[1]); if (o.elements.length !== 1) process.exit(2); console.log(o.elements[0].outputFile)' "./$main_dir/output-metadata.json")"
  test_apk="$(node -e 'const o = require(process.argv[1]); if (o.elements.length !== 1) process.exit(2); console.log(o.elements[0].outputFile)' "./$test_dir/output-metadata.json")"
  application_id="$(node -e 'console.log(require(process.argv[1]).applicationId)' "./$main_dir/output-metadata.json")"
  if [ -z "$application_id" ] || [ ! -f "$main_dir/$app_apk" ] || [ ! -f "$test_dir/$test_apk" ]; then
    record "Android 仪器测试" "FAIL" "APK 元数据与产物不一致" "$(( $(now) - t0 ))"
    return
  fi
  add_cmd 'ADB 使用 V058_ADB（或本机 SDK）并通过 V058_ANDROID_SERIAL 定位设备'
  local -a adb=("$adb_tool" -s "$serial")
  local runner="$application_id.test/androidx.test.runner.AndroidJUnitRunner"
  local -a runner_args=(-w -r)
  [ -n "$DEVICE_CLASS" ] && runner_args+=(-e class "$DEVICE_CLASS")
  add_cmd "adb install -r -t --no-streaming '$main_dir/$app_apk'"
  add_cmd "adb install -r -t --no-streaming '$test_dir/$test_apk'"
  add_cmd "adb shell am instrument ${runner_args[*]} $runner"
  if ! "${adb[@]}" install -r -t --no-streaming "$main_dir/$app_apk" >"$log_device" 2>&1 ||
     ! "${adb[@]}" install -r -t --no-streaming "$test_dir/$test_apk" >>"$log_device" 2>&1; then
    record "Android 仪器测试" "FAIL" "覆盖安装失败（详见 ${log_device##*/}）" "$(( $(now) - t0 ))"
    return
  fi
  test_report="$OUT_DIR/verify-$STAMP.instrumentation.log"
  "${adb[@]}" shell am instrument "${runner_args[@]}" "$runner" >"$test_report" 2>&1
  local code=$?
  add_cmd "node tools/verify/instrumentation-result.mjs '$test_report' $code"
  result="$(node tools/verify/instrumentation-result.mjs "$test_report" "$code")"
  local parse_code=$?
  if [ "$parse_code" -gt 1 ]; then
    record "Android 仪器测试" "FAIL" "仪器测试日志无法解析（详见 ${test_report##*/}）" "$(( $(now) - t0 ))"
    return
  fi
  result_status="${result%%$'\t'*}"
  result_detail="${result#*$'\t'}"
  case "$result_status" in
    PASS|WARN|FAIL) record "Android 仪器测试" "$result_status" "$result_detail（详见 ${test_report##*/}）" "$(( $(now) - t0 ))" ;;
    *) record "Android 仪器测试" "FAIL" "仪器测试解析结果无效（详见 ${test_report##*/}）" "$(( $(now) - t0 ))" ;;
  esac
}

[ "$DO_STATIC" = 1 ] && run_static
[ "$DO_UNIT" = 1 ] && run_unit
[ "$DO_GOLDEN" = 1 ] && run_golden
[ "$DO_APK" = 1 ] && run_apk
[ "$DO_DEVICE" = 1 ] && run_device

# ---------------------------------------------------------------- report
{
  echo "# 验证报告 $STAMP"
  echo ""
  echo "- 分支：$BT$BRANCH$BT"
  echo "- 提交：$BT$HEAD_SHA$BT（共 $COMMITS 个提交）"
  echo "- 未提交文件数：$DIRTY"
  echo "- 工作区：$BT$ROOT$BT"
  [ -n "${JAVA_HOME:-}" ] && echo "- JAVA_HOME：$BT$JAVA_HOME$BT"
  [ "$STRICT" = 1 ] && echo "- 模式：$BT--strict$BT"
  echo "- 总耗时：$(( $(now) - START_TS ))s"
  echo ""
  echo "| 检查项 | 结果 | 详情 | 耗时 |"
  echo "|---|---|---|---|"
  printf '%s\n' "${ROWS[@]}"
  echo ""
  if [ "$DO_GOLDEN" = 1 ] && [ ${#GOLDEN_ROWS[@]} -gt 0 ]; then
    echo "## 金线数字"
    echo ""
    echo "| 类别 | rows | evaluated | top1 | top3 | 来源 | 结果 |"
    echo "|---|---|---|---|---|---|---|"
    printf '%s\n' "${GOLDEN_ROWS[@]}"
    echo ""
    echo "> ${BT}english$BT 在 JVM 上 ${BT}evaluated=0$BT（fixture 没有拉丁读音），数字取"
    echo "> ${BT}tools/eval/english-gate.mjs$BT 的 ${BT}gate[english]$BT；其余三类来自"
    echo "> $BT$RESULTS_DIR/TEST-*.xml$BT 的 $BT<system-out>$BT。"
    echo ""
  fi
  if [ "$DO_APK" = 1 ] && [ ${#APK_FACTS[@]} -gt 0 ]; then
    echo "## APK 产物"
    echo ""
    printf '%s\n' "${APK_FACTS[@]}"
    echo ""
  fi
  echo "## 复现命令"
  echo ""
  echo "本次实际执行过的命令，原文、按执行顺序："
  echo ""
  echo '```bash'
  printf '%s\n' "${RUN_CMDS[@]}"
  echo '```'
  echo ""
  echo "- 完整日志：$BT$LOG$BT"
  if [ -f "$OUT_DIR/verify-$STAMP.golden.log" ]; then
    echo "- 金线日志：$BT$OUT_DIR/verify-$STAMP.golden.log$BT"
  fi
  if [ -f "$OUT_DIR/verify-$STAMP.english.log" ]; then
    echo "- english 门禁日志：$BT$OUT_DIR/verify-$STAMP.english.log$BT"
  fi
  if [ -f "$OUT_DIR/verify-$STAMP.apk.log" ]; then
    echo "- APK 日志：$BT$OUT_DIR/verify-$STAMP.apk.log$BT"
  fi
  echo ""
  if [ "$TOTAL_FAIL" = 0 ] && [ "$WARN_COUNT" -gt 0 ]; then
    echo "**结论：无失败项；$WARN_COUNT 项 WARN，具体限制见上表。**"
  elif [ "$TOTAL_FAIL" = 0 ]; then
    echo "**结论：全部通过。**"
  else
    echo "**结论：存在失败项，不可交付。**"
  fi
} >"$REPORT"

say ""
say "report: $REPORT"
if [ "$TOTAL_FAIL" = 0 ]; then
  say "RESULT: PASS"
  exit 0
else
  say "RESULT: FAIL"
  exit 1
fi
