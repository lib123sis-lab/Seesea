# 验证工具链（V2）

`tools/verify.sh` 是「能不能交付」的统一入口：跑检查、写成可归档的 Markdown 报告、任何一项失败就非 0 退出。

```sh
sh tools/verify.sh                    # 默认 = --static --unit
sh tools/verify.sh --static           # 静态检查，不需要 Gradle（秒级）
sh tools/verify.sh --static --strict  # 缺同名 *Test.kt 直接失败
sh tools/verify.sh --unit             # JVM 单测
sh tools/verify.sh --golden           # 金线测试 + word/phrase/ninekey/english 数字
sh tools/verify.sh --apk              # assembleDebug，记录体积/SHA-256/HEAD/提交数
sh tools/verify.sh --all              # 四档全跑
V058_ANDROID_SERIAL=序列号 sh tools/verify.sh --device-class 包名.测试类
V058_ANDROID_SERIAL=序列号 sh tools/verify.sh --device-all  # 显式全量，仅隔离设备
sh tools/verify.sh --out DIR          # 报告目录（默认 reports/verify）
```

报告固定写到 `reports/verify/verify-<YYYYmmdd-HHMMSS>.md`，同目录还有每一步的 `*.log`。

## 各档做什么

| 档 | 内容 | 失败条件 |
|---|---|---|
| `--static` | Kotlin/Java 主源码单文件 ≤800 行（存量文件上限见 `tools/verify/line-budget-allow.txt`）、主源码无 `println`/`printStackTrace`、TODO/FIXME ≤20、改动类有同名 `*Test.kt`、文案 key 完整（`tools/strings-check.mjs`） | 行数、调试残留、待办数量或文案任一超标即失败。同名测试默认 WARN，`--strict` 时 FAIL。 |
| `--unit` | `sh gradlew :app:testDebugUnitTest --offline --continue --no-daemon`，用 `tools/verify/count-tests.mjs` 汇总 tests/failures/errors/skipped | `BUILD FAILED` 或 gradle 非 0 |
| `--golden` | 跑 `CandidateGoldenTest` / `NineKeyGoldenCasesTest` / `GoldenScoringTest`，解析 XML 里的四类数字 | 测试失败，或四类里有任何一类「未找到数字」 |
| `--apk` | `sh gradlew :app:assembleDebug --offline --no-daemon`，记录产物路径、字节数、完整 SHA-256、HEAD、提交数 | 构建失败或找不到产物 |

GitHub Conventions 工作流对行数同时检查 PR 目标分支的实际长度。已超限文件缩短后，后续 PR 的上限随之降低。该工作流还核对 `critical-tests.txt` 中指定的源码和测试路径。Android 工作流负责执行 JVM 测试。

`node tools/audit/dead-code.mjs --check-api` 检查 Kotlin 顶层声明和显式可见性的成员，读取主源码、测试、Android 资源及 JNI 文本。存量条目按文件、声明类型和名称记录，PR 不得新增存量条目。扫描按标识符计数，重名、递归、编译生成和运行时拼接名称需要进一步分析。该命令只读，历史报告用原命令单独生成。

## Android 仪器测试

`--device-class` 运行明确列出的测试类，可用逗号分隔；无类名的 `--device` 会在访问设备或构建前拒绝。`--device-all` 显式运行完整测试集，只适用于已经隔离的测试设备：其中有测试会操作目标应用数据或系统剪贴板。`--all` 不包含设备阶段。运行设备阶段会覆盖安装 debug 应用和测试 APK；设备必须通过 `V058_ANDROID_SERIAL` 明确指定，可用 `V058_ADB` 指定 adb 路径。

仪器日志由 `instrumentation-result.mjs` 检查测试事件、最终 runner 状态及 shell 退出码。单项失败、进程崩溃、截断或没有任何真正通过的测试均为 FAIL；部分通过但存在假设跳过或忽略项时为 WARN，报告包含通过和跳过计数及跳过测试名。AndroidJUnitRunner 的最终 `INSTRUMENTATION_CODE: -1` 表示正常结束，与单项错误状态码 `INSTRUMENTATION_STATUS_CODE: -1` 不同。WARN 不计为完整覆盖；完整原始日志仍保存在报告目录。

## 文案 key 从哪查

`node tools/strings-check.mjs`（零依赖）以 `app/src/main/res/values/strings.xml`（527 个 key）
为基准，对比其它 `values-*/strings.xml`，分两段输出：

- 「缺失 key」：基准有、翻译没有 —— 该语言会回落英文；
- 「多余 key」：翻译有、基准已删 —— 通常是重构后的残留。

任一未豁免项存在就 `exit 1`，`--static` 因此 FAIL。确有原因不改的 key 登记在
`tools/verify/strings-allow.txt`：每行 `key`（对所有语言生效）或 `values-zh-rTW:key`
（只对该目录生效），`#` 起注释；豁免项仍会打印在「已豁免」段，只是不判失败。
`node tools/strings-check.mjs --self-test` 用内联小样本验证解析/对比/豁免逻辑本身没坏。

## 金线数字从哪来

`CandidateGoldenTest` 每个类别往 stdout 打一行：

```
golden category=word rows=1173 evaluated=1173 top1=0.9974 top3=1.0000 gated
```

Gradle 把它收进 `app/build/test-results/testDebugUnitTest/TEST-*.xml` 的 `<system-out>`，
`tools/verify/parse-golden.mjs` 逐行匹配，输出 `OK|MISSING` 加五列数字。

`english` 在 JVM 上恒为 `evaluated=0`（fixture 没有拉丁读音），所以它的数字不取 XML，
改取 `node tools/eval/english-gate.mjs` 的 `gate[english] rows=... top1=... top3=...`。
解析不到时报告明确写「未找到数字」并把该项判 FAIL——不会用 0 冒充通过。

`--golden` 一次 Gradle 调用跑三类测试（`--tests '*CandidateGoldenTest' --tests '*NineKeyGoldenCasesTest'
--tests '*GoldenScoringTest'`）。`NineKeyGoldenCasesTest.knownRankingGaps` 用 JUnit assumption
按当下数据跳过，报告里 `skipped=1` 指它，不是失败。

**资产门禁不在这里**：`tools/check-all.sh`（APK 资产/词典完整性）仍要单独跑，它用的是
`gradlew.bat` 和硬编码的 JAVA_HOME，塞进 GOLDEN 会和本工具的三类 `--tests` 重复执行。

`--golden` 每次先 `rm -f TEST-*.xml` 再跑，强制 Gradle 重新执行测试：宁可多花 2–4 分钟，
也不拿上一次报告的数字冒充这一次。解析不到就写「未找到数字」并 FAIL。

## `--strict`

「改动类有测试」的判定是：新增/修改的 `app/src/main/java/**/*.kt` 必须有同名文件
`<Base>Test.kt`（`CandidateGoldenTest` 这种 `*Test.kt` 后缀也算）。只被别的测试间接引用、
没有同名测试文件的，详情里标「仅间接覆盖」。

- 默认：WARN，不阻塞（存量欠账太多）。
- `--strict`：FAIL。

## 耗时参考（本机，Windows + msys）

| 档 | 冷构建 | 热构建 |
|---|---|---|
| `--static` | 9–10s（不碰 Gradle） | 同左 |
| `--golden` | 约 6m（首次 KSP + 编译 unit test） | 约 3m40s（主要是三个测试类重新执行） |
| `--apk` | 约 6–8m（首次编译 debug 变体） | 见本次报告 |

`--static` 的 800 行检查用一次 `xargs wc -l` 统计全部文件，避免逐文件 fork
（Windows 上每个进程约 30ms，逐文件会慢一倍）。

## 复现命令

报告最后一节「复现命令」按执行顺序列出本次真正跑过的命令原文（`git`、`sh gradlew ...`、
`node tools/verify/*.mjs`、`node tools/eval/english-gate.mjs`、`wc -c`、`sha256sum`），
可以直接复制重跑。静态检查里逐文件循环的 `wc`/`find` 以模板形式列出。

## 报告结构

`reports/verify/verify-<stamp>.md` 依次是：

1. 头部：分支、HEAD、提交数、未提交文件数、工作区、JAVA_HOME、总耗时。
2. 检查项总表：`| 检查项 | 结果 | 详情 | 耗时 |`，PASS/WARN/FAIL 一眼可读。
3. 「金线数字」（仅 `--golden`）：word/phrase/ninekey/english 的 rows、evaluated、top1、top3 与来源文件。
4. 「APK 产物」（仅 `--apk`）：路径、字节数、完整 SHA-256、HEAD、提交数、耗时。
5. 「复现命令」：本次真正执行过的命令原文，按顺序，可直接复制重跑。
6. 日志路径与结论。

同目录还会有 `verify-<stamp>.log`（总日志）与 `verify-<stamp>.{golden,english,apk,unit}.log`（各档 Gradle 输出）。
这些是运行产物，不进 git。

## 并行车道约定

- 一律 `sh gradlew`（本机 `./gradlew` 会 exit 126）。
- **不调用 `gradlew --stop`**：并行车道各跑各的 daemon，杀别人的 daemon 会让别人的构建随机失败。
- Gradle 用 `--no-daemon`。
- JDK 17：优先环境变量 `JAVA_HOME`，否则自动找与本车道同级的 `../toolchain/jdk/jdk-17*`。
- 新建车道用 `tools/lane-new.sh <名字> [起始提交]`（从主线拷入，补齐 `local.properties`
  与 `tools/apk-local-maven` 下未跟踪的 `.aar`）。
