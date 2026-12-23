## Seesea 0.78 原生库核验

0.78 增加 libseesea_ink.so，共 31 个 ARM64 库。手写库的构建命令和来源见[手写文档](../HANDWRITING-CASIA-RESEARCH.md)。以下保留 0.70 的历史核验记录。

# Seesea 0.70 原生来源与核验

[原生锁文件](../../tools/native70/lock.json)记录 19 个上游 gitlink、6 份原始归档和 30 个 ARM64 文件的 SHA-256。来源为 [fcitx5-android 历史树](https://github.com/fcitx5-android/fcitx5-android/tree/d7e5df6ec2e6f1346684093253e8add918af3226)。本地保存的 GitHub 递归树与 .gitmodules 的 19 条路径逐一相符，5 条位于 lib，14 条位于 plugin。上游树选取依据见 [84/85 个交集文件匹配的记录](../development-v058/iteration18/c2-native-20261021/CHECKPOINT.md)。项目自己的 Git 索引仍缺这些 gitlink。恢复时采用独立目录，避免变更工程现有索引及构建方式。

## 从仓库根目录运行

Python 3.10+，只用标准库。默认核对 .gitmodules 的路径、URL 和现有库。传入 APK 额外拒绝缺失、额外、重复或哈希变化的原生库。

~~~sh
python tools/native70/audit.py --apk path/to/app.apk
curl -fL 'https://api.github.com/repos/fcitx5-android/fcitx5-android/git/trees/d7e5df6ec2e6f1346684093253e8add918af3226?recursive=1' -o upstream-tree.json
python tools/native70/audit.py --tree upstream-tree.json
python tools/native70/audit.py --restore ../seesea-native-src --all-plugins
~~~

还原脚本按精确提交取源码，省略 --all-plugins 仅取 lib 下五个仓库及额外依赖 kenlm。既有检出目录须提交相同、干净、来源相同。还原仅覆盖上游基线，不自动施加项目补丁。--archives 可核对原始归档目录，文件名见锁文件。由托管平台重新压缩的归档可能具有不同哈希。

~~~sh
python tools/native70/audit.py --archives path/to/original-archives
python tools/native70/audit.py --llvm path/to/ndk/28.0.13004108/toolchains/llvm/prebuilt/windows-x86_64 --jna path/to/jna-5.18.1.aar
python tools/native70/audit.py --rebuilt path/to/independent-build/arm64-v8a
~~~

--rebuilt 用于独立构建或还原完成后逐文件比对，不执行编译。应传入另外生成的产物目录。原有 [基于索引的检查](../../tools/ci/audit_native_sources.py) 继续独立运行。

## 逐库对应关系

以下名称省略 lib 前缀和 .so 后缀。仓库产物哈希见锁文件 arm64。列出的参考代码和原始文件是核对起点。

| 数量 | 库 | 来源与当前证据 |
|---:|---|---|
| 1 | c++_shared | NDK 28.0.13004108 sysroot 的 aarch64-linux-android 运行库，llvm-strip --strip-unneeded 后逐字节相同 |
| 1 | jnidispatch | net.java.dev.jna:jna:5.18.1@aar 中的 ARM64 库，执行同一 strip 操作后逐字节相同 |
| 1 | IMECore | [九键构建记录](../development-v058/iteration18/nine-key-20261022/android-build-manifest.json) SHA-256 与现文件一致。libime 1bae6919，附带 C2、九键改动 |
| 1 | IMEPinyin | [重建脚本和补丁](../../tools/native/README.md)，核对九键和整句查询接口。旧 README 的 274 导出基线不能替代当前文件的哈希 |
| 1 | IMETable | libime 上游对应组件 |
| 3 | Fcitx5Config、Fcitx5Core、Fcitx5Utils | fcitx5 8bdc4ec0 |
| 5 | clipboard、fullwidth、imselector、spell、unicode | fcitx5 核心附加模块 |
| 6 | chttrans、pinyin、pinyinhelper、punctuation、table、scel2org5 | fcitx5-chinese-addons d231148d 及项目 patches/t9。pinyin 当前哈希与早期九键记录不同 |
| 1 | luaaddonloader | fcitx5-lua b2f2a558 |
| 4 | androidfrontend、androidkeyboard、androidnotification、native-lib | app/src/main/cpp 含对应组件和 native-lib.cpp，现有 JNI 二进制与 10 月构建记录哈希不同 |
| 1 | c2pinned | app/src/main/cpp/pinned，旧构建哈希见 docs/archive/PROJECT_STATUS-history-20261111.md |
| 1 | seesea_hy | [生成脚本](../../tools/hy-native/Build.ps1) 使用 llama.cpp 1e411d8f5a1e23525fa3265dfb4bd76265465397 |
| 2 | onnxruntime、onnxruntime4j_jni | ONNX Runtime Android 1.22.0 为项目记录的依赖，需核对原始 AAR |
| 2 | onnxrt117xx、sherpa-onnx-jni | 0.76 的 Qwen3-ASR 使用静态链接的 sherpa-onnx 2.0.4，JNI 不依赖 libonnxrt117xx.so。包中仍包含独立运行库。参见 [语音模型与许可](../../app/src/main/assets/voice/NOTICE.txt)。 |

2026-12-18 在本机对照历史递归树、六份源码归档、工作树与 0.69.3 Debug 安装包，全部哈希检查通过。NDK 与 JNA 两项实测还原通过。其余组件仍需独立从来源重建或匹配上游制品，尤其是历次重编译的 JNI 和拼音库。上述核验只覆盖文件对应关系。

## 0.70 构建核对

使用 Python 3.11+ 和 curl 运行 `python tools/native70/archives.py ../upstream-archives`，核验每份 tar 归档中的提交注释、文件数量与整包 SHA-256。已在本机核验 19 份归档，其中 fcitx5 和 prebuilt 使用本机历史归档，其余通过 codeload 下载。核对结果见 [归档锁文件](../../tools/native70/archives.json)。这项记录与 Git 索引中的子模块状态分开统计。

正式签名 APK、独立目录构建的 APK 各有 30 个 ARM64 文件通过哈希比对。JNI 构造函数、候选与预编辑回调字段、ELF 对齐由 tools/release/verify_runtime.py 在最终 APK 检查。
