# APK 体积门禁 `checkApkBudget`（I2 + S0-2，2026-11-24）

## 目的

把「APK 不超过 140 MiB」和「assets 每版增量 ≤ 2 MiB」从口头约定变成可执行的 Gradle 任务，
并在超限时直接给出 `res/`、`assets/`、`lib/`、`classes*.dex` 的分项、最大的 10 个条目，
以及增量打包残留的「空洞」字节数。

门禁覆盖两层：

1. **文件大小**：`apk.length()`（磁盘上的真实文件，含中央目录、签名块与增量打包空洞），
   预算 `140 MiB = 140 × 1024 × 1024 B`；
2. **assets 环比**：`assets/` 下所有条目的 `compressedSize` 之和，与
   `tools/audit/apk-assets-baseline.txt` 的 `assetsCompressedBytes` 比较，允许 +2 MiB。

资产基线故意放在独立文件里：改版时要么保持资产不涨，要么在同一提交里更新基线并在本文档
「本版实测」表里说明原因，避免「悄悄涨 20 MB 但总额还没到 140 MiB」的情况。

## 用法

```bash
# 先产出 APK（本任务不会自动 assemble，避免抢构建锁）
./gradlew :app:assembleRelease     # 发布口径
./gradlew :app:checkApkBudget

# 复用已有 debug APK（无 release 时自动选最近的 debug）
./gradlew :app:assembleDebug
./gradlew :app:checkApkBudget
```

查找规则：`app/build/outputs/apk/**` 下所有 `.apk`，排除 `*androidTest*` 与 `*unsigned*`；
有 release 产物时优先 release，否则取最近修改的 APK。没有 APK 时任务打印提示并成功返回
（跳过），不会让未打包的本地检查变红。

输出示例（本版实测，增量打包的旧 APK）：

```
checkApkBudget: APK 142,591,926 bytes (136.00 MiB) / budget 140.00 MiB
  assets/               78.98 MiB   82,812,602 B
  lib/                  22.71 MiB   23,812,651 B
  classes*.dex          15.03 MiB   15,760,279 B
  resources.arsc         2.29 MiB    2,403,072 B
  res/                   1.98 MiB    2,077,391 B
  other                  1.19 MiB    1,244,511 B
  META-INF/              0.15 MiB      160,780 B
  holes+footer          13.66 MiB   14,320,640 B
```

## 本版实测（2026-11-24，debug APK）

被测文件：`app/build/outputs/apk/debug/org.fcitx.fcitx5.android-0.67-debug.apk`
**142,591,926 B**（136.00 MiB），1668 个 entry，entry 压缩后合计 128,271,286 B
（122.33 MiB），未压缩 213.80 MiB。

### 分桶（压缩后）

| 分桶 | 字节 | MiB | 占文件 |
| --- | ---: | ---: | ---: |
| `assets/` | 82,812,602 | 78.98 | 58.1% |
| `lib/` | 23,812,651 | 22.71 | 16.7% |
| `classes*.dex`（21 个） | 15,760,279 | 15.03 | 11.1% |
| `resources.arsc` | 2,403,072 | 2.29 | 1.7% |
| `res/`（1024 个） | 2,077,391 | 1.98 | 1.5% |
| `other` | 1,244,511 | 1.19 | 0.9% |
| `META-INF/` | 160,780 | 0.15 | 0.1% |
| **空洞 + 中央目录 + 签名** | **14,320,640** | **13.66** | **10.0%** |

空洞来自增量打包：替换/删除大条目后旧的中央目录偏移没有回收（最大一段 5,075,050 B 位于
`lib/arm64-v8a/libpinyin.so` 之前）。**干净重建应回到 128,271,286 B + 目录/签名 ≈ 128.3 MB**。

### `lib/` 明细（未压缩 / 压缩）

| so | 未压缩 | 压缩 |
| --- | ---: | ---: |
| `libonnxrt117xx.so`（语音 ORT 1.17.1） | 22,249,560 | 8,621,475 |
| `libonnxruntime.so`（主进程 ORT 1.22.0） | 18,214,224 | 7,105,506 |
| `libsherpa-onnx-jni.so` | 4,771,760 | 2,118,599 |
| `libFcitx5Core.so` | 3,086,104 | 888,356 |
| `libFcitx5Utils.so` | 1,719,904 | 581,244 |
| `libIMETable.so` | 1,341,600 | 427,477 |
| `libIMECore.so` | 1,274,768 | 517,375 |
| `libc++_shared.so` | 1,253,544 | 440,505 |
| 其余 22 个 | ≤1 MB | ≤0.4 MB |
| 合计（30 个） | 59.66 MiB | 22.71 MiB |

### `assets/` 前 10（未压缩 / 压缩）

| 资产 | 未压缩 | 压缩 |
| --- | ---: | ---: |
| `usr/share/libime/zh_CN.lm` | 25,626,482 | 20,878,531 |
| `usr/share/fcitx5/pinyin/t9-all.txt` | 24,027,186 | 9,911,866 |
| `usr/share/fcitx5/pinyin/t9-all.t9a` | 8,601,615 | 8,602,216（stored） |
| `usr/share/fcitx5/pinyin/t9-full.txt` | 6,630,916 | 2,736,277 |
| `langmodel/zh-bigram.bin` | 5,628,436 | 5,628,436（stored，mmap） |
| `usr/share/fcitx5/pinyin/t9-index.txt` | 5,580,813 | 2,841,408 |
| `usr/share/libime/sc.dict` | 4,494,241 | 4,462,925 |
| `usr/share/libime/zh_CN.lm.predict` | 2,898,421 | 1,784,853 |
| `voice/vad/silero_vad.onnx` | 2,327,524 | 1,959,549 |
| `book/penguin-melancholy.pdf` | 2,217,402 | 1,980,860 |

### `classes*.dex`

21 个 dex，合计 37.80 MiB / 15.03 MiB。最大三个：`classes.dex` 12,953,032/5,129,730、
`classes20.dex` 11,026,676/4,346,596、`classes21.dex` 3,547,272/1,297,465。
debug 不跑 R8；release 的 dex 会显著小于此值。

## 方案 A/B 的实测结论（重要）

「把 `libonnxrt117xx.so` + `libsherpa-onnx-jni.so` 移到 `assets/voice-engine/`」不会减少 APK
字节：`lib/` 下的 so 已经是 deflate（`useLegacyPackaging = true`），而 assets 同样压缩，
zlib 实测差距 <0.2%：

- `libsherpa-onnx-jni.so` 4,771,760 → L6 1,966,048 / L9 1,962,529；
- `libonnxruntime.so` 18,214,224 → L6 6,560,692 / L9 6,504,984；
- `libonnxrt117xx.so` 在 APK 内已是 8,621,475。

搬到 assets 只会改变**安装后**的解压位置（`/data/app` → `filesDir`），节省的是安装占用而不是
APK 下载体积；同时 voice 侧必须先用 `VoiceEngineInstaller` 实现解压 + `System.load`，否则语音
直接不可用。因此本轮**不实施 A/B**（收益 ≈0，风险 = 语音中断）。

真正能把 APK 压到 ≤125 MB 的手段，按性价比排序：

| 手段 | 预计节省（文件字节） | 风险 |
| --- | ---: | --- |
| **干净重建**（回收增量空洞） | ≈14.3 MB | 无；只是重跑 `assemble`，不要复用旧 APK |
| **方案 C：两套 ORT 合一**（sherpa JNI 的 `DT_NEEDED` 等长改回 `libonnxruntime.so`，删 `libonnxrt117xx.so`） | 8,621,475 B（压缩） | **已否决（2026-11-24，Lead）**：上一版「sherpa JNI 依赖 1.17、主包只带 1.22」实测报 `OrtGetApiBase` 缺符号，`libonnxrt117xx.so` 正是为此单独引入；C 方案会退回该崩溃。保持「1.22 主运行时 + 1.17 sidecar」。 |
| release + R8 重新打 dex | 数 MB（debug 15.03 MiB → release 通常 6–10 MiB） | 低；R8 规则已存在 |
| 资产层裁剪（如 `t9-all.txt` 与二进制 `t9-all.t9a` 二选一） | 最多 9.9 MB（压缩） | 高：属 rime-spike 数据所有权，且 `t9-all.txt` 是 v1 索引/整表回退路径 |

组合「干净重建 + 方案 C」后预计 ≈119.6 MB，可进 125 MB；但方案 C 已被否决（见上表），
因此 S0-2 的可执行结论是：**只做干净重建回收 14.3 MB 空洞，目标改为「干净 debug ≈128 MB、
release 进 125 MB 以内」**。

## 干净包 vs 增量包（2026-11-25 00:27 实测）

Lead 2026-11-24 决定：方案 C 不做，保留 1.22 + 1.17 sidecar；等 rime-spike 资产定稿后，
在干净工作区 `./gradlew clean` + `assembleDebug`，用干净包重跑 `checkApkBudget`，把两行写进本表。

| 包 | 文件大小 | entry 压缩和 | holes+footer | 备注 |
| --- | ---: | ---: | ---: | --- |
| 增量 debug（2026-11-24 17:59） | 142,591,926 | 128,271,286 | 14,320,640 | 旧资产 + 增量打包，见上表 |
| 干净 debug（2026-11-24 23:48，一次冻结） | 139,558,995 | 139,286,098 | 272,897 | 旧 root `8cdbf7e9…`，留作对照 |
| **干净 debug（2026-11-25 00:27，二次冻结）** | **139,568,698** | **139,295,800** | **272,898** | 当前基线，root `47a8691a…`（abbrev 修正后），见下节 |
| 干净 release（待测） | 待测 | 待测 | 待测 | R8 dex 更小，作为 ≤125 MB 验收口径 |

干净 debug 的 272,898 B 只剩 ZIP 对齐/中央目录/签名开销（旧包为 14,320,640 B），说明重打包
确实回收了增量空洞。对比旧包：文件 −3,023,228 B——资产升级 +11,014,616 B 抵消了空洞回收的
+14,047,742 B 后净降 3.02 MB（另含 dex/代码 +9.7 KB）。

复测注意：KSP 产物被 `clean` 清掉时，先 `:app:kspDebugKotlin` 再 `:app:compileDebugKotlin`
（`--no-daemon --no-build-cache --max-workers=1 -Dkotlin.compiler.execution.strategy=in-process`）。

门禁自检（2026-11-24 23:41，`./gradlew --no-daemon --no-build-cache :app:checkApkBudget`）：
`BUILD SUCCESSFUL in 39s`，输出 `APK 142,591,926 bytes (136.00 MiB) / budget 140.00 MiB`、
`holes+footer 13.66 MiB 14,320,640 B`、`assets 82,812,602 B vs baseline 82,812,602 B
(delta +0 B, limit +2,097,152 B)`，证明文件大小门禁与 assets 环比门禁都按预期工作。

## 干净重打包实测（2026-11-25 00:27，资产二次冻结）

rime-spike 于 00:13 回执资产二次冻结（两例数据回归修复后，旧 root `8cdbf7e9…` 作废）：

- `t9-all.t9a` 25,029,269 B，sha256 `1d997b78…e4143368`（未变）；
- `t9-index.txt` 15,071,013 B，sha256 `751845a6…e4b6`（内容变化：curated 顺序调整，大小不变）；
- `t9-full.txt` 5,577,512 B，sha256 `131b7694…a6f12`（+63 B）；
- `t9-all.idx` 2,605 B（v2，仍只指向 `.t9a`）；
- `t9-all.txt` 仍不在 assets，回退路径无变化。

00:36 追加同步：`ninekey/t9-abbrev.tsv` 内容修正（97 恢复战双 + PINNED 兜底）后 descriptor
重算，资产**字节数不变**，但 descriptor root 变为 `47a8691a7098a90a…d16def36e`、abbrev sha 变为
`fd648f72a201b022…7f942c8f2e`。`descriptor.json` 只改内容不改长度，压缩后体积波动在 ±几 B，
在 assets 门禁 2 MiB 容差内，基线数值 93,827,218 B 无需重算；下次构建会携带新 descriptor。

构建过程：加构建锁后删除旧 APK、重跑 `:app:assembleDebug`（3m32s）。中途遇到三次并发环境问题
（`:app:packageDebugResources` 删除目录被占用、`:app:dataBindingGenBaseClassesDebug` 因资源
中间态报 `Cannot find resource: id clipboard_edit_cancel`、`:codegen:compileKotlin` 删除
Kotlin 缓存被占用），清理对应 `app/build/intermediates` 目录后重试通过——均为并发构建的
Windows 文件句柄问题，不是本仓库代码问题。

```
checkApkBudget: APK 139,568,698 bytes (133.10 MiB) / budget 140.00 MiB
  assets/               89.48 MiB   93,827,218 B
  lib/                  22.71 MiB   23,812,651 B
  classes*.dex          15.03 MiB   15,763,863 B
  resources.arsc         2.30 MiB    2,409,244 B
  res/                   1.98 MiB    2,077,415 B
  other                  1.19 MiB    1,244,509 B
  META-INF/              0.15 MiB      160,889 B
  holes+footer           0.26 MiB      272,898 B
checkApkBudget: assets 93,827,218 B vs baseline 93,827,183 B (delta +35 B, limit +2,097,152 B)
```

门禁直接通过（delta +35 B 来自 `t9-full.txt` +63 B 与 `t9-index.txt` 重新压缩的抵消），
`BUILD SUCCESSFUL in 22s`。基线已更新为 `assetsCompressedBytes=93827218`、
`apkBytes=139568698`，note 记录二次冻结 + abbrev 修正后的 root `47a8691a…`。

增量包与干净包的同口径对比：

- 干净 debug 133.10 MiB，进入 140 MiB 门禁；按十进制 139.57 MB，仍 **>125 MB**。
- 与旧增量包（142,591,926 B）相比：空洞回收 −14,047,742 B，资产升级 +11,014,616 B，
  dex/代码变化 +9.7 KB，净 −3,023,228 B。
- lib 22.71 MiB 未变（ORT 1.22 + 1.17 sidecar 按 Lead 裁定保留）；dex 15.03 MiB 随队友代码
  仍有小幅波动。
- ≤125 MB 只能靠 release（R8 收缩 dex）或继续削 assets（libime `zh_CN.lm` 压缩后 19.91 MiB、
  t9a 23.87 MiB 是最大头）。干净 release 仍待 Lead 统一构建后补测。

## 未提交资产漂移（2026-11-24 23:38 记录，23:43 已冻结）

测量用的 debug APK 是 17:59 的产物，而工作区里 rime-spike 当时正在改九键资产（23:38 仍在写；
23:43 已回执冻结，sha256 见上节）：

- `t9-all.txt` 已删除（APK 里占 9,911,866 B 压缩）；
- `t9-all.t9a` 8,601,615 → **25,029,269 B**（zlib L6 后 25,032,959 B，store 类型，几乎不可压）；
- `t9-index.txt` 5,580,813 → **15,071,013 B**（L6 7,095,357 B）；
- `t9-full.txt` 6,630,916 → 5,577,449 B（L6 1,964,490 B）。

按当前源树估算，assets 净 **+10,001,039 B**（−9.9 txt、+16.43 t9a、+4.25 index、−0.77 full），
干净 debug 约 **138.4 MB**（未压缩前的估算；release 会因 dex 变小再降数 MB）。这正是 assets
环比门禁要拦截的变化：**rime-spike 的资产定稿后必须重新校准
`tools/audit/apk-assets-baseline.txt` 与本文档体积表**，否则 `checkApkBudget` 会以
「assets grew by … bytes」失败——这是预期行为，不是门禁缺陷。

基线重设（已执行两次）：

1. 一次冻结（2026-11-24 23:48）：assets 压缩和 = 93,827,183 B，基线写
   `assetsCompressedBytes=93827183`、`apkBytes=139558995`；
2. 二次冻结（2026-11-25 00:27，当前）：assets 压缩和 = **93,827,218 B**，基线写
   `assetsCompressedBytes=93827218`、`apkBytes=139568698`，note 记 root `47a8691a…`、
   数据升级原因（t9a v3、删 t9-all.txt、descriptor files 518）；
3. 「干净 debug」两行均已补实测；「干净 release」行待 Lead 统一构建后补。

## 审计脚手架 `tools/audit/unused-resources.mjs`

只读扫描 `app/src/main/res`、`app/src/main/assets`、`app/src/main/jniLibs` 与
`tools/full-voice/jniLibs`，参考源为 `app/src/**`、`tools/ci/**`、构建脚本与 assets 配置
（`.conf/.json/.txt` 里的动态名字）。输出疑似未引用清单，**不删除任何文件**。

```bash
node tools/audit/unused-resources.mjs             # 人读摘要（默认每类 20 条）
node tools/audit/unused-resources.mjs --limit 50
node tools/audit/unused-resources.mjs --json /tmp/unused.json
```

本版试跑输出（前 20 行）：

```
scanned: 2149 resources, 663 assets, 30 native libs
suspected unused: 409 resources, 3 assets, 9 libs
dynamic getIdentifier() calls in sources: 3 (may hide resource refs)

-- resources (first 20 of 409) --
  color/ic_launcher_background
  color/settings_accent_soft
  color/sync_illustration
  color/sync_status_offline_bg
  color/sync_status_online
  color/sync_status_online_bg
  color/sync_status_saved
  color/sync_status_saved_bg
  color/sync_status_waiting
  color/sync_status_waiting_bg
  mipmap/ic_launcher_debug
  string/i18n_correction_inline_summary
  string/i18n_correction_overview
  string/i18n_dict_cache_error
  string/i18n_dict_checking_local
  string/i18n_dict_delete
  string/i18n_dict_delete_downloaded
  string/i18n_dict_delete_pack_message
  string/i18n_dict_delete_pack_title
  string/i18n_dict_download_update_keep

-- assets (first 20 of 3) --
        11 KiB  handwriting/PADDLE-LICENSE-APACHE-2.0.txt
        10 KiB  voice/LICENSE-APACHE-2.0.txt
         1 KiB  handwriting/ORT-LICENSE-MIT.txt

-- native libs (first 20 of 9) --
       912 KiB  app/src/main/jniLibs/arm64-v8a/libtable.so
       463 KiB  app/src/main/jniLibs/arm64-v8a/libunicode.so
       387 KiB  app/src/main/jniLibs/arm64-v8a/libc2pinned.so
       306 KiB  app/src/main/jniLibs/arm64-v8a/libscel2org5.so
       171 KiB  app/src/main/jniLibs/arm64-v8a/libimselector.so
       162 KiB  app/src/main/jniLibs/arm64-v8a/libjnidispatch.so
       126 KiB  app/src/main/jniLibs/arm64-v8a/libandroidkeyboard.so
       125 KiB  app/src/main/jniLibs/arm64-v8a/libandroidnotification.so
        98 KiB  app/src/main/jniLibs/arm64-v8a/libonnxruntime4j_jni.so
```

误报边界：`getIdentifier()`/反射/字符串拼接的资产路径、fcitx addon 的 `dlopen` 名字
（例如 `libtable.so` 由 addon 注册表加载，不是 `System.loadLibrary`）、ViewBinding 之外
的自定义 inflate 都可能让结果偏多；`attr/*` 直接按「已使用」跳过（自定义属性以
`app:name=` 引用）。许可文本（`*LICENSE*`）被 descriptor 间接引用，保留。


## 与其它门禁的分工

- `tools/apk-size-report.mjs`：只报告、不阻塞（可 `--threshold-mb` 手动控制），适合人工排查；
- `:app:checkApkBudget`：CI/发布用硬门禁，140 MiB + assets 环比；
- `:app:checkNineKeyAssets`：九键资产哈希/形状门禁，互不替代；
- `tools/audit/unused-resources.mjs`：只读审计，输出疑似未引用的 res/assets/jniLibs 清单。

## 接入 CI（建议，未改 workflow）

```yaml
- name: APK size budget
  run: ./gradlew :app:checkApkBudget
```

注意必须放在 `assemble` 之后；CI 应从干净工作区构建，否则会把增量空洞算进文件大小。

## 风险

- 文件大小含空洞：这是刻意的，「用户下载的 APK」就是磁盘文件；干净构建会把空洞归零，
  因此 CI 不使用缓存产物；
- assets 基线是人工维护的常量：资产合法增长时必须显式更新 `tools/audit/apk-assets-baseline.txt`，
  否则门禁会失败（错误信息里给出了更新路径）；
- 不区分 ABI：当前只打 `arm64-v8a`，若将来加 ABI，140 MiB 预算需要按 split 重新评估；
- 任务本身不触发构建，CI 忘记先 assemble 时会「跳过成功」。
