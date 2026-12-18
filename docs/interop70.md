# Seesea 0.70 多端互联验收

2026-12-18 在 Windows 上以 JDK 17、Gradle 8.14.3 自带的 Kotlin 编译器和 .NET SDK 8.0.426 运行。

|范围|结果|
|---|---|
|Android LocalSend JVM|39 项通过|
|Windows 客户端 Release 自检|149 项 PASS，SELF-CHECK OK，编译零警告、零错误|
|Android JVM 发往 Windows|6 次请求，1 次文字回调，5 个文件完成，2 个中断结果符合预期|
|Windows 发往 Android JVM|1 条多行中英文文本和 3 个文件通过，逐文件校验 SHA-256|

双向回环均使用各自客户端的 TLS 实现和证书指纹校验。测试从 Android 端真实监听端口生成设备信息，避免 Windows 缓存错误端口。文件包含 64 MiB 加 64 KiB、空文件、带空格的中文名。另测模拟 408、取消后拒绝上传、中断清理及重新确认。夹具只使用本机临时目录中的合成内容。文本送达由接收回调校验，不写系统剪贴板。

## 复现

在项目根目录使用 PowerShell，提前设置 JAVA_HOME、DOTNET_ROOT、GRADLE_HOME，后者指向解压的 Gradle 8.14.3 目录。

~~~powershell
python tools/ci/run_localsend_host_tests.py --gradle-lib "$env:GRADLE_HOME/lib" --java "$env:JAVA_HOME/bin/java.exe" --windows-dotnet "$env:DOTNET_ROOT/dotnet.exe"
./tools/ci/test_localsend_windows.ps1 -Dotnet "$env:DOTNET_ROOT/dotnet.exe" -EvidenceDirectory "$env:TEMP/seesea-interop70-headless"
~~~

本次覆盖主机协议层与桌面自检。实体手机与电脑之间的局域网发现、系统剪贴板写入、后台通知和接收确认界面需要单独做设备验收。
