# 独立复现 ARM64 JNI 词库转换库

当前 Gradle 打包流程直接取用 `app/src/main/jniLibs/arm64-v8a/libnative-lib.so`。改动 `app/src/main/cpp/native-lib.cpp` 后，应同步核对预编译库和 `lock.json`。原始 gitlink、第三方归档及 0.70 历史核验记录见[原生来源说明](../../docs/native70/README.md)。

## 离线输入

在 Windows x64 使用 Python 3.10+ 和 NDK 28.0.13004108。准备好两个本地依赖目录。脚本不下载依赖。

- `C2_ROOT` 包含 `android-prefix/usr/include/Fcitx5` 下的 Utils、Config、Core、Module 头文件，以及 `prebuilt/{boost,libuv}/arm64-v8a` 中的头文件和三个静态库。
- `IME_INTEGRATION` 包含 `headers/libime` 下与当前拼音库匹配的 Android 头文件，以及 `addons/im/pinyin/customphrase.cpp` 和同名头文件。libime 项目补丁见[拼音库构建说明](../native/README.md)。
- 仓库内使用 `app/src/main/cpp` 的桥接代码和 `androidaddonloader` 源文件，以及 ARM64 预编译的 Fcitx5 和 libime 共享库。检查所有库时还需检出 `tools/full-voice` 下的原生库。

在仓库根目录运行以下 PowerShell 命令。将环境变量指向本机现有目录，输出文件选择仓库外的新路径。

```powershell
$llvm = Join-Path $env:ANDROID_NDK_HOME 'toolchains/llvm/prebuilt/windows-x86_64'
python -B tools/native70/audit.py --llvm $llvm
python -B tools/native70/rebuild_jni.py --llvm $llvm --core $env:C2_ROOT --integration $env:IME_INTEGRATION --out ../jni-check/libnative-lib.so
python -B tools/native70/audit.py --llvm $llvm --apk $env:SEESEA_APK
```

## 核验范围

- 默认审计比对 JNI 源码、项目头文件和当前 29 个 ARM64 库的 SHA-256。指定 `--llvm` 还会验证两个词库转换入口、显式关闭输出文件所需的 C++ 符号、随包运行库及每个 ELF 的动态依赖，包括 ONNX JNI 对当前运行库的引用。
- 指定 `--apk` 后按 ZIP 内实际条目逐个核对，拒绝增删、重复或内容变化的库。旧版 ONNX 运行库和 JNA 桥接库已退出当前清单，重建不再需要 JNA AAR，历史归档也不能回填到新包。
- 复编脚本额外校验 NDK 版本、三个静态库和两个自定义短语文件。它按 Android API 23、C++20、Release 和共享 C++ 运行库配置重编三个翻译单元，链接后执行 `llvm-strip --strip-unneeded`。源码参数使用正斜杠，防止 Fcitx 日志宏嵌入 Windows 绝对路径。
- 只有产物 SHA-256 与 `lock.json` 的 `arm64.libnative-lib.so` 一致时才写出新文件。脚本不会覆盖工作树或自动更新锁。外部 SDK 的其余头文件通过最终产物比对间接核验。此流程复现 JNI 桥接库，其他共享库仍使用已锁定的预编译文件。
