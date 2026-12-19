# Seesea 0.70 · Android 发布构建

Android 23+，ARM64，applicationId `org.fcitx.fcitx5.android`，versionCode 1412（历史标签 `v0.70` 为 1392）。仅维护一个产品。开发包使用独立的 .debug 包名。Android 按包名和签名判断更新，旧调试版用户应先导出备份，保留旧应用直至确认数据迁移。保留正式签名及独立的加密恢复备份。

## 从源码构建

使用 JDK 17、Android SDK 35、Build Tools 35.0.1、Python 3.11+、Gradle Wrapper 8.14.3。设置 JAVA_HOME 和 ANDROID_HOME。Git 检出时先执行 git lfs pull。源码归档直接包含大文件。首次构建需能下载 Gradle 依赖。已缓存时可加 --offline。Windows 使用 gradlew.bat。

~~~sh
chmod +x gradlew
./gradlew --max-workers=2 :lib:lexicon:test :app:testDebugUnitTest :app:assembleRelease
python tools/assets70/audit.py
apk=$(find app/build/outputs/apk/release -name '*.apk' -print -quit)
python tools/ci/check_bundled_payload.py "$apk"
python tools/native70/audit.py --apk "$apk"
python tools/assets70/audit.py --apk "$apk"
python tools/release/verify_runtime.py "$apk"
~~~

正式构建运行 Android Lint、R8、资源压缩和 APK 资源核验。AGP 8.13.0 使用 FE10 运行 Lint，避免 Kotlin DSL 字段触发 K2 UAST 分析异常。运行时检查覆盖 30 个 ARM64 ELF、16 KiB LOAD 段对齐、ONNX JNI 构造函数与弱引用回调所依赖的持有字段。

## 本地签名与核验

仅在首次建立新应用签名时运行 `tools/release/sign-local.ps1 -Initialize`。Windows 以当前账户 DPAPI 保护口令。后续版本沿用原有密钥。私钥和收款配置独立于源码与 CI。正式分发之前必须完成受控离线恢复演练，DPAPI 文件本身依赖原账户环境。

~~~powershell
$apk = (Get-ChildItem app/build/outputs/apk/release/*.apk).FullName
./tools/release/sign-local.ps1 -Apk $apk -Output ./Seesea-0.70-arm64-v8a.apk
~~~

对签名后的 APK 重跑四项包核验。CI 生成未签名校验制品，正式发布使用本机签名、已在模拟器实际安装验证的同一份文件。个人赞助配置由构建者提供，配置资源可从 APK 提取。

## 模拟器回归

使用 API 35 Google APIs、1080×2400、支持 ARM64 转译的隔离模拟器。测试编辑器在 review/auto/M-23b/fixture-app。安装签名包及编辑器，启用 Seesea 并设置为当前输入法。默认南看海主题、默认高度。先选择二十六键，再切换九键。替换下面的模拟器序号。

~~~sh
python tools/release/emulator_taps.py adb emulator-5584 3
python tools/release/emulator_taps.py adb emulator-5584 2 --nine
~~~

核对提交内容、组合状态和输入法进程连续性。脚本只接受模拟器。语音识别需要 ARM64 原生执行环境。模拟器可验证界面和音频文件，不代表麦克风与实机功耗。

## 工程维护

app/src/main 包含输入服务、设置、模型与主题。lib/lexicon 维护词库排序和分段逻辑。tools/lexicon 管理词表构建。修改词表后重建 SLX，并逐项复核差异。保留编辑器会话和 revision 校验，输入状态切换必须同步。改动应同时提供复现步骤、回归用例及实测结果。

- [原生来源和重建说明](native70/README.md)
- [数据和模型清单](assets70/README.md)
- [局域网协议回归](interop70.md)
- [资源许可](../RESOURCE_LICENSES.md)
- [项目许可证](../LICENSE)

## 公开范围

源码快照以 tools/release/source_snapshot.py 导出至空目录，排除本机配置、历史记录与付款资源。tools/release/history_scan.py 扫描本地可达 Git 文件对象，仅报告路径模式与常见密钥特征。分发前须复核第三方表情、词库和影像授权、各原生库对应源码、个人资料、公开范围及正式签名兼容性。
