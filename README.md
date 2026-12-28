# Seesea · Android 开源输入法

**简体中文** · [繁體中文](README.zh-TW.md) · [English](README.en.md) · [日本語](README.ja.md) · [한국어](README.ko.md) · [Français](README.fr.md) · [Deutsch](README.de.md) · [Русский](README.ru.md)

Seesea 是一款基于 Fcitx5 for Android 的开源输入法。你可以切换多种语言和键盘布局，在键盘上直接手写，或用语音输入。拼音、手写识别、语音识别和翻译都在设备上运行。

[官网](https://lib123sis-lab.github.io/Seesea/) · [两分钟认识 Seesea](https://lib123sis-lab.github.io/Seesea/Seesea-overview.mp4) · [支持开发者](https://lib123sis-lab.github.io/Seesea/support.html)

**[⚡ 官网加速下载](https://lib123sis-lab.github.io/Seesea/#download)　·　[最新正式版 0.81（1742）](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81)　·　[0.70 用户迁移](https://lib123sis-lab.github.io/Seesea/#migration)**

> 国内用户请优先使用官网。支持并行下载、备用线路和分段校验。GitHub Latest 指向 0.81 正式版。

Android APK 1650.50 MB（1,650,497,146 字节） · Windows EXE 79.72 MB（79,717,326 字节）

| 下载方式 | Android 6+ · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub 原站 | [下载 APK](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-arm64-v8a.apk) | [下载 EXE](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 国内备用镜像（第三方代理） | [APK 镜像](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-arm64-v8a.apk) | [EXE 镜像](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 官网提速下载 | [APK 并行下载](https://lib123sis-lab.github.io/Seesea/#download) | [EXE 并行下载](https://lib123sis-lab.github.io/Seesea/#windows) |

Windows EXE 可与 Android 手机和平板双向互传剪贴板内容和文件。将设备连到同一局域网，在两端开启多端互联，选择附近设备发送，并在接收端确认。

三条线路对应同一个正式版 APK。支持并行下载的浏览器会自动分段校验。使用第三方镜像后，请核对 [SHA-256](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt)。

[发布说明与校验值](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.81) · [开发接入](docs/INTEGRATION.md) · [贡献指南](CONTRIBUTING.md) · [讨论与建议](https://github.com/lib123sis-lab/Seesea/discussions)

## 0.81（1742）正式版与旧版迁移

### 0.81 更新（1742）

- 轻点「键盘布局」轮换全尺寸、单手、左右手分区和悬浮，长按直接选择。手机也能拖动悬浮键盘边缘调整大小，还能为指定应用自动启用悬浮键盘。
- 新增逐字注音，打字和手写候选都能显示带声调的拼音。改进繁体候选与上屏的一致性。拼音纠错选项移到「候选与联想」，新装默认关闭，升级保留原有设置。
- 不同主题可分别设置液态玻璃和主体色，键盘亮度可调至 150%。渐变主题新增流光动效，水景和宇宙支持动态预览。
- 可选 10 种按键音色，包括系统键音和阿德利企鹅。按键可逐个启用、隐身或关闭，上滑和斜滑手势更易识别。
- 翻译药丸的语言勾选和排序立即保存。备份支持音色、键盘布局、主题亮度和语言顺序。修复语音输入时背景消失，统一剪贴板图片和文字的长按操作。

[数据使用声明](DATA-RIGHTS.md) · 独立评测数据采用 MITNC 1.0。Seesea 禁止 Anthropic 及其关联企业使用 Seesea 有权保留的数据。软件和第三方资源沿用各自许可。

已安装 0.72、0.74、0.76、0.78 或 0.80（1702、1712、1722）的用户可在「关于 → 检查更新」升级至 0.81（1742）。匹配原安装包时优先增量下载，校验失败时回退到完整 APK。建议使用 Wi-Fi。

正式版使用独立包名 `seesea.ime`。0.70 正式版请手动下载 [0.71 迁移版](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.71)。覆盖安装后先将 ZIP 导出到下载目录，再检查更新获取独立应用 0.72，再从 0.72 更新至 0.81。保留旧版直到导入和核对完成。调试版用户请直接导出 ZIP，安装 0.81 后手动导入。

## 安装

支持 Android 6.0 及以上的 ARM64 设备，安装包已包含离线模型。安装后在系统输入法设置中启用并选择 Seesea。开发包使用独立的 `.debug` 包名，迁移前请先导出备份，确认数据已恢复后再移除旧应用。

## 从一个小功能开始

| 你想做什么 | 从这里开始 |
|---|---|
| 给自己的应用加九键拼音消歧 | [可独立运行的示例](examples/candidates/CandidateExample.kt) · [JVM 模块](lib/lexicon) |
| 改善某个词的候选排序 | [词库生成](tools/lexicon/SEESEA_LEXICON.md) · [提交可复现的输入样例](https://github.com/lib123sis-lab/Seesea/issues/new?template=candidate.yml) |
| 接入本地引擎、手写、语音或翻译 | [接口索引和生命周期](docs/INTEGRATION.md) |
| 研究局域网传输 | [Android 实现](app/src/main/java/org/fcitx/fcitx5/android/data/localsend) · [Windows 实现](desktop/clipboard-sync) · [互测记录](docs/interop70.md) |
| 修改主题和动画 | [主题实现](app/src/main/java/org/fcitx/fcitx5/android/data/theme) · [天体运动资料](docs/celestial-motion.md) |

## 获取源码

0.81（1742）的完整源码包和[代码阅读包](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-code.zip)随正式版发布。旧包名用户请继续使用 0.71 迁移入口。

Windows 本地构建可使用 PowerShell 7.2 以上版本执行 `pwsh -File tools/release/build-local.ps1`。该入口不写入 Gradle 构建缓存，成功后校验并清理重复的资源副本。需要保留中间文件时添加 `-KeepCopies`。

[0.81 完整源码](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-source.zip) 包含模型与词库。使用 Git 检出时请启用 Git LFS。签名和本地赞助配置由发布者单独提供。

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

若检出后大文件仍是 Git LFS 指针，可在工程根目录运行 `python tools/release/restore_snapshot_assets.py Seesea-0.81-source.zip`，也可以直接解压完整源码包。

需要 JDK 17。Android 工程使用 SDK 35、Build Tools 35.0.1 和 Python 3.11+。Windows 将 `./gradlew` 换为 `.\gradlew.bat`。网络受限时可下载 [0.81 构建源码快照](https://github.com/lib123sis-lab/Seesea/releases/download/v0.81/Seesea-0.81-source.zip)，其中已包含实际大文件。最新开发示例和协作文档见主分支。

[构建与测试](docs/RELEASE72.md) · [原生库来源](docs/native70/README.md) · [模型和资源清单](docs/assets70/README.md) · [上游项目](https://github.com/fcitx5-android/fcitx5-android) · [LICENSE](LICENSE)

公开工程使用随附的 29 个 ARM64 库。19 个上游基线有固定提交和归档校验，部分历史 JNI、拼音库的精确重建仍待验证。发布签名和个人赞助配置由发布者本地提供。

## 参与

欢迎用中文或英文提交 [问题](https://github.com/lib123sis-lab/Seesea/issues/new/choose)、[接入提案](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml) 或 [Pull Request](https://github.com/lib123sis-lab/Seesea/compare)。请用合成样例复现问题，避免公开私人输入记录。
