# 重建 libIMEPinyin.so 和 libIMECore.so

`app/src/main/jniLibs/arm64-v8a/libIMEPinyin.so` 是预编译产物。上游源码不直接在本仓的 `app/src/main/cpp`（那里的代码不参与这个库的构建）。本目录提供固定上游和补丁的构建方式。下表记录现役基线。应用前三个补丁后的构建增加了独立整句查询接口，应保留原 274 个导出并增加 `PinyinContext::setLookupNBest` 和 `PinyinContext::usesExactLookup`。

## 复现出的目标

| 项 | 值 |
|---|---|
| 文件大小 | 576,664 字节 |
| sha256 | `ed806297b4cade12f8db147b8d138e39ccf3d609236489c30229128c0b635537` |
| 导出符号 | `llvm-nm -D --defined-only` 共 **274** 个 |
| 必须存在的九键符号 | `useNineKey`、`setUseNineKey`、`parseUserNineKey`、`nineKeyToSyllablesWithFuzzyFlags`、`PinyinMatchState::useNineKey`、`PinyinDictionary::enabledPhrasePrior` |

274 这个数字不是装饰：出厂库就是 274。如果重建后少于它，说明缺九键补丁；缺了九键符号，`libpinyin.so` 会在 `dlopen` 阶段失败，键盘只输出拉丁字母。历史上因此崩过、也空过键，教训见 CHANGELOG 的 1142/1152/1162 段。

## 输入

1. 上游 libime 源码，提交 `1bae6919`（tarball 解压后目录名为 `fcitx-libime-1bae691`）。
2. `patches/0001-nine-key.patch`：九键输入支持（`useNineKey`、九键音节切分、`PinyinMatchState` 九键状态）。
3. `patches/0002-c2-learning-and-history-tie-break.patch`：C2 学习计划（`learningPlan`、`enabledPhrasePrior`）与**同分决胜**（分数相同时按"历史命中 > 固定 > 词形升序"，不引入任何正权重，因为 libime 大量候选并列，加权重会破坏 319/319 的 top1 一致性）。
4. `patches/0003-context-lookup-nbest.patch` 为独立查询上下文增加候选数和分差上限，并使用精确读音。常规输入沿用引擎参数。
5. `patches/0004-datrie-lazy-io.patch` 使词典读写仅在流失败时构造原来的异常，保留双数组字典的二进制格式和读写顺序。
6. 依赖：为 arm64-v8a 构建的 fcitx5 + Fcitx5Utils（`>= 5.1.13`）与 zstd，装进一个 prefix（本机历史路径 `android-packages`，来自 fcitx5-for-android 的 arm64 构建）。
7. ECM（Extra CMake Modules）1.x，单独 prefix（本机历史路径 `ecm-prefix`）。

## 步骤

```bash
# 0. 准备变量
NDK=<android-sdk>/ndk/28.0.13004108
ECM_PREFIX=<ecm 安装前缀>
DEPS_PREFIX=<fcitx5 arm64 依赖前缀>
SRC_TARBALL=<fcitx-libime-1bae691.tar.gz>
OUT=<输出目录>

# 1. 解压 + 打补丁
tar xzf "$SRC_TARBALL" -C "$OUT/src"
cd "$OUT/src/fcitx-libime-1bae691"
patch -p1 < <本目录>/patches/0001-nine-key.patch
patch -p1 < <本目录>/patches/0002-c2-learning-and-history-tie-break.patch
patch -p1 < <本目录>/patches/0003-context-lookup-nbest.patch
patch -p1 < <本目录>/patches/0004-datrie-lazy-io.patch

# 2. 配置（Ninja + NDK 工具链）
cmake -S . -B "$OUT/build" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-23 \
  -DCMAKE_BUILD_TYPE=RelWithDebInfo \
  -DCMAKE_PREFIX_PATH="$DEPS_PREFIX" \
  -DECM_DIR="$ECM_PREFIX/share/ECM/cmake" \
  -DBUILD_SHARED_LIBS=ON \
  -DBUILD_SHARED_FCITX_ADDON=ON \
  -DENABLE_DATA=OFF -DENABLE_DOC=OFF -DENABLE_TEST=OFF -DENABLE_TOOLS=OFF

# 3. 构建 + 裁剪 + 校验
cmake --build "$OUT/build" --target libIMEPinyin libIMECore
"$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip" --strip-unneeded "$OUT/build/bin/libIMECore.so"
sha256sum "$OUT/build/bin/libIMECore.so"  # 与 tools/native70/lock.json 核对
"$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip" -s "$OUT/build/bin/libIMEPinyin.so"
"$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-nm" -D --defined-only \
  "$OUT/build/bin/libIMEPinyin.so" | wc -l     # 期望 276
"$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-nm" -D --defined-only \
  "$OUT/build/bin/libIMEPinyin.so" | grep useNineKey   # 期望 2 行
"$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-nm" -D --defined-only \
  "$OUT/build/bin/libIMEPinyin.so" | grep setLookupNBest

# 4. 核对锁与导出后落盘
cp "$OUT/build/bin/libIMECore.so" app/src/main/jniLibs/arm64-v8a/libIMECore.so
cp "$OUT/build/bin/libIMEPinyin.so" app/src/main/jniLibs/arm64-v8a/libIMEPinyin.so
```

`tools/native/build-libime-android.ps1` 是上面步骤的 PowerShell 封装，可读作参考实现。

### 使用已有的 ARM64 构建缓存复查词典核心

`python -B tools/native/rebuild-core.py --help` 列出所需路径。仅对匹配 `relink-inputs.json` 的原始对象、未应用 0004 的源树和预编译依赖使用此路径。脚本在新的外部目录重建修改前后两个库，核对两份摘要、动态符号、链接依赖和段对齐，不覆盖项目内的库。缺少所需对象时请走完整源码编译流程。

## 验证引擎行为（host 侧）

补丁树里带 libime 的 host 测试。历史验收方式：用同一份源码在宿主平台构建 `libime` 测试程序，跑

- `ranking`：319 条语料，要求 **319/319** top1 与基线一致；
- `plan`：42754 条学习计划断言全部通过。

注意：**不能靠"加正权重"提升 top1**。历史实验里 alpha ≥ 0.001 就会让 289/319 条的 top1 发生变化——候选本身大量同分，任何权重都会打散并列。所以顺序只能是"分数降序 → 固定 → 历史命中 → 词形升序"，这也是 0002 补丁的做法。

## 已知边界

- 本目录只覆盖 `libIMEPinyin.so`。`libnative-lib.so` 是更早的预编译 JNI 库，没有源码，不要试图通过改 `app/src/main/cpp` 修复它。
- 依赖 prefix（fcitx5 arm64）不在本仓内，需要按 fcitx5-for-android 的方式自行构建；仓库只保证"补丁 + 源码 + 构建参数 + 产物校验值"这条链是确定的。
