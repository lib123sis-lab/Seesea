# tools/contracts

可复核的键盘布局契约与数据一致性脚本。目录内没有构建产物，所有脚本只读，不修改仓库文件。

## 目录

| 路径 | 作用 |
| --- | --- |
| `layouts/ninekey-sentence.json` | 九键句子键盘（`NineKeySentenceKeyboard`）四行布局契约 |
| `layouts/text.json` | 26 键（`TextKeyboard`）四行布局契约 |
| `check-descriptor.mjs` | 校验 `app/src/main/assets/descriptor.json` 与资产树/整体 SHA-256 |
| `check-layouts.mjs` | 校验布局契约的结构（宽度预算、动作编码、键类型） |
| `gestures.json` | 手势语义契约：空格/退格滑动、候选长按菜单、三语引导文案与源码锚点 |
| `check-gestures.mjs` | 校验手势契约、源码锚点、三语引导文案 |
| `check-theme-tokens.mjs` | 校验 21 个主题色 token 在 `Theme` 四类表示、11 个内置主题与 2.0/2.1 迁移中一致 |
| `check-sync-protocol.mjs` | 校验 Android / Windows / 协议文档的帧类型、magic、长度、版本与配对卡常量 |

对应测试：`app/src/test/java/org/fcitx/fcitx5/android/input/keyboard/dsl/LayoutSpecConsistencyTest.kt`。
测试从 `user.dir` 逐级向上查找 `tools/contracts/layouts/`，因此在仓库根或 `app/` 下执行 Gradle 单测都能找到契约文件。

## 布局契约

JSON 中一行对应键盘一行，`keys` 顺序即渲染顺序。字段：

- `label` / `alt`：文字键的主标签与 AltText；`imageViewId` 为图片键的 `R.id` 名字（两者可同时存在，`SpaceKey` 就是文字 + viewId）。
- `width`：`KeyDef.Appearance.percentWidth`。每行和必须 ≤ 1；最多一个 0 宽键（由 `BaseKeyboard` 分配剩余宽度）。
- `variant`：`Normal` / `AltForeground` / `Alternative` / `Accent`。
- `press` / `longPress` / `repeat` / `swipe` / `doubleTap`：动作编码，见下。
- `popupKeyboard` / `popupPreview` / `popupAltPreview` / `popupMenu`：弹层断言；未写则不检查。

动作编码：`FcitxKeyAction:Q`、`NineKeyAction:2`、`SymAction:BackSpace|space|Return`、
`CapsAction:true|false`、`LayoutSwitchAction:?123`、`LangSwitchAction`、`LangSwitchLongAction`、
`ShowInputMethodPickerAction`、`ClearAllTextAction`、`SpaceLongPressAction`、`SendAction`。

新增/调整键盘时：

1. 改真实 `Layout` 后同步改 JSON；
2. `node tools/contracts/check-layouts.mjs`；
3. 跑 `LayoutSpecConsistencyTest`（Gradle：`./gradlew :app:testDebugUnitTest --tests '*LayoutSpecConsistencyTest'`）。

`LayoutSpecBuilder` / `layoutSpec { row(textKey(...), digitKey(...)) }` 提供 Kotlin 侧的 DSL 骨架；
`nineKeyContractCanBeRebuiltWithDsl` 用 DSL 重建九键契约并逐字段对比 JSON，证明两者等价。
生产代码不依赖该 DSL，测试是纯 JVM（只需要 JUnit4，无需 Robolectric）。

## 手势契约（UNI-6）

`gestures.json` 把三个容易漂移的手势写成可执行契约：

- **空格**：左右滑动按 `countX` 重复发 `FcitxKey_Left/Right`，阈值 10dp；长按打开输入模式选择器。
- **退格**：点按/重复删除；左滑并停触发 `ClearAllTextAction`（确认对话框后清空整个输入框）；
  有组合或候选时左滑松手取消组合，空闲时左滑移动选区、左滑松手删除选区。
- **候选长按**：本地候选只有「忘记候选词」；引擎候选先拉 `getCandidateActions`，再把忘记合并进去；
  引擎没有 action 时当前不弹菜单（`knownGaps` 已记录）。

`check-gestures.mjs` 同时校验 `BaseKeyboard` / `CommonKeyActionListener` /
`FcitxInputMethodService` / `KeyDefPreset` / `HorizontalCandidateComponent` 的源码锚点，
以及简中、繁体、英文三份引导文案。`knownGaps` 只警告、不失败，用来记录“文案承诺与实现边界”的差异。

## 主题 token 与同步协议（PAT-4）

- `check-theme-tokens.mjs`：以 `Theme.kt` 的 21 个 `abstract val ...: Int` 为唯一来源，
  校验 `Custom` / `Builtin` / `Monet` 主构造、`Runtime` 代理、`ThemePreset` 的 11 个内置主题
  都覆盖同一集合；同时检查 2.1 / 2.0 / 1.0 迁移只写已知 token、版本顺序与 `knownVersions` 一致，
  并禁止 `DesignTokens.kt` 重新引入颜色（颜色只留在 `Theme.kt`）。
- `check-sync-protocol.mjs`：对拍 `ClipboardCipher.java`、`RelayEnvelope.java`、`LinkProfile.java`、
  `FileTransferWire.java`、`PairingShare.kt` 与 Windows `Protocol.cs` / `FileTransfer.cs` / `SyncNode.cs`：
  帧类型 1..14、`FCITXCLIP1` 头部 90 字节、`FCITXRELAY1` 头 89 字节、`PLNK` v2 固定 21 字节、
  `FCITXFILE1` v1 前缀 12 字节、`FCITXLAN1` 配对卡上限，以及两端版本拒绝路径。
  它不测 socket/加密实现，只钉住两端共享的字节级常量。

## 脚本

```bash
node tools/contracts/check-layouts.mjs [--json]
node tools/contracts/check-gestures.mjs [--json]
node tools/contracts/check-descriptor.mjs [--quick] [--json]
node tools/contracts/check-theme-tokens.mjs [--json]
node tools/contracts/check-sync-protocol.mjs [--json]
node tools/check-ninekey-assets.mjs --check [--json]
```

- **check-layouts**：结构校验；退出码 0/1，输入缺失为 2。
- **check-descriptor**：默认全量遍历 `app/src/main/assets`，按 `app/build.gradle.kts` 的
  `DataDescriptorPluginExtension.excludes` 排除目录/文件，比较每个文件 SHA-256、多余/缺失条目，
  并用 `sha256(按路径排序的 "path" + "value" 以 ", " 连接)` 重算顶层 `sha256`。
  `--quick` 只查拼音三表（`customphrase`、`t9-index.txt`、`t9-en.txt`）与整体哈希。
  注意：桌面端资产树里存在被 `ignoreAssetsPattern` 排除、但不在 descriptor excludes 里的文件
  （如 `voice/` 下的模型），全量检查按 descriptor excludes 过滤；改 `app/build.gradle.kts` 的
  excludes 时请同步脚本里的 `EXCLUDED_DIRS` / `EXCLUDED_FILES`。
- **check-ninekey-assets**：只读检查当前资产的 descriptor 哈希、结构、精选词覆盖和打包一致性；
  它不证明资产可从原始语料重新生成。真实生成一致性须使用 `tools/gen_t9_index.py --check`
  并提供完整且已核验来源的输入；缺少输入时检查未完成，不得报告为通过。详见 `tools/ci/t9-provenance.md`。
  `tools/lexicon/check-t9-index.mjs` 及其生成器保留作历史参考：前者把当前 asset 当输入，无法发现
  任意删除或重排；后者不保留 v2 头，不应用于覆盖当前资产。

## 测试夹具（R5）

位于 `app/src/test/java/org/fcitx/fcitx5/android/testing/`，供键盘/候选测试复用：

| 类 | 说明 |
| --- | --- |
| `FakeFcitxAPI` | 显式实现 `FcitxAPI` 全部抽象成员；记录 reset/select/activate/sendKey/paging 调用，可配置候选与返回值 |
| `FakeInputConnection` | `Proxy` 动态实现 `android.view.inputmethod.InputConnection`，记录 commit/composing/delete/keyEvent；避免手写 30+ 抽象方法 |
| `FakeInputMethodService` | 纯 Kotlin 的 service 形状替身；**不继承** `android.app.Service`（JVM 单测无 Robolectric，无法构造真 Service） |
| `FakeLexicon` | 三张本地表 + `candidates(digits)`，可直接复用 `NineKeyCandidateRules` 的解析与排序 |

限制：`FakeInputConnection` 只实现测试用到的回调，其余按返回类型返回默认值；`FakeFcitxAPI`
的事件流用 `MutableSharedFlow`，测试需自行 `runTest`/`runBlocking` 收集。没有引入 Robolectric、
MockK 或新依赖。

## 测试覆盖（S3 / R2 / R5 / UNI-6）

| 测试类 | 用例 | 覆盖点 |
| --- | --- | --- |
| `NineKeyCandidateFuzzTest` | 5 | 固定种子 100,000 次属性检查：候选有界/去重、t9-index/customphrase/t9-en 解析不崩且保持不变量、缓冲增长不超过 96、`LocalCandidates` 随机操作后状态自洽 |
| `LayoutSpecConsistencyTest` | 4 | 两份 JSON 契约与真实 `Layout` 逐键一致、九键契约可由 DSL 重建、行宽预算合法 |
| `GestureSemanticsContractTest` | 3 | 空格按/长按、九键退格长按清空、26 键退格无长按清空；与 `gestures.json` 对应 |
| `FakeFixturesTest` | 4 | Fake API 调用记录、Proxy InputConnection 记录、假词库 5259/65/842657 优先级、分页候选 |

运行（需要 JDK/Gradle 的环境）：

```bash
./gradlew :app:testDebugUnitTest --tests '*NineKeyCandidateFuzzTest' \
  --tests '*LayoutSpecConsistencyTest' --tests '*GestureSemanticsContractTest' \
  --tests '*FakeFixturesTest'
```

模糊测试是确定性的：失败时重跑会得到同一输入序列；若需排查，先把 `Random(0x5EED2026L)`
换成小迭代次数并打印用例输入。

## 与 CI 的关系

仓库构建环境可能没有 JDK/Node，本地先跑脚本能在不开 Gradle 的情况下挡住大部分契约错误。
建议 CI 在单测前加：

```bash
node tools/contracts/check-layouts.mjs
node tools/contracts/check-gestures.mjs
node tools/contracts/check-descriptor.mjs --quick
node tools/contracts/check-theme-tokens.mjs
node tools/contracts/check-sync-protocol.mjs
node tools/check-ninekey-assets.mjs --check
```

`tools/ci/run_checks.mjs` 已把三个新脚本串进 host 检查链（UNI-6 手势、PAT-4 主题与同步协议）。

全量 `check-descriptor.mjs` 读取整个 assets（数百 MB），适合发版前跑，不适合每次提交。
