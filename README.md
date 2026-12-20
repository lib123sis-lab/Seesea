# Seesea

**[⚡ 官网加速下载](https://lib123sis-lab.github.io/Seesea/#download)　·　[最新正式版 0.72](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.72)　·　[0.70 用户迁移](https://lib123sis-lab.github.io/Seesea/#migration)**

> 国内用户请优先使用官网。支持并行下载、备用线路和分段校验。GitHub Latest 为旧版保留，新用户请直接下载 0.72。

适用于 Android 的中文输入法，基于 Fcitx5 for Android。拼音、手写、语音识别和翻译在本机运行。开启多端互联后，可以在局域网内手动选择设备发送文件或剪贴板内容。

| 下载方式 | Android 6+ · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub 原站 | [下载 APK](https://github.com/lib123sis-lab/Seesea/releases/download/v0.72/Seesea-0.72-arm64-v8a.apk) | [下载 EXE](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.70/Seesea-Windows-x64.exe) |
| 国内备用镜像（第三方代理） | [APK 镜像](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.72/Seesea-0.72-arm64-v8a.apk) | [EXE 镜像](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.70/Seesea-Windows-x64.exe) |
| 官网提速下载 | [APK 并行下载](https://lib123sis-lab.github.io/Seesea/#download) | [EXE 并行下载](https://lib123sis-lab.github.io/Seesea/#windows) |

Windows EXE 可与 Android 手机和平板双向互传剪贴板内容和文件。将设备连到同一局域网，在两端开启多端互联，选择附近设备发送，并在接收端确认。

三条线路对应同一个正式版 APK。支持并行下载的浏览器会自动分段校验。使用第三方镜像后，请核对 [SHA-256](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt)。

[发布说明与校验值](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.72) · [开发接入](docs/INTEGRATION.md) · [贡献指南](CONTRIBUTING.md) · [讨论与建议](https://github.com/lib123sis-lab/Seesea/discussions)

## 0.72（1432）正式版与旧版迁移

正式版使用独立包名 `seesea.ime`。GitHub Latest 保留给 [0.71 迁移版](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.71)。已安装原签名 0.70 正式版的用户可在「关于 → 检查更新」获取 0.71，安装后先将 ZIP 导出到下载目录，再检查更新获取独立应用 0.72。保留旧版直到导入和核对完成。调试版用户请直接导出 ZIP，安装 0.72 后手动导入。

## 安装

Android 6.0 及以上，ARM64。完整安装包约 817 MB，内置离线模型。安装后在系统输入法设置中启用并选择 Seesea。开发包使用独立的 `.debug` 包名，迁移前请先导出备份，确认数据已恢复后再移除旧应用。

## 从一个小功能开始

| 你想做什么 | 从这里开始 |
|---|---|
| 给自己的应用加九键拼音消歧 | [可独立运行的示例](examples/candidates/CandidateExample.kt) · [JVM 模块](lib/lexicon) |
| 改善某个词的候选排序 | [词库生成](tools/lexicon/SEESEA_LEXICON.md) · [提交可复现的输入样例](https://github.com/lib123sis-lab/Seesea/issues/new?template=candidate.yml) |
| 接入本地引擎、手写、语音或翻译 | [接口索引和生命周期](docs/INTEGRATION.md) |
| 研究局域网传输 | [Android 实现](app/src/main/java/org/fcitx/fcitx5/android/data/localsend) · [Windows 实现](desktop/clipboard-sync) · [互测记录](docs/interop70.md) |
| 修改主题和动画 | [主题实现](app/src/main/java/org/fcitx/fcitx5/android/data/theme) · [天体运动资料](docs/celestial-motion.md) |

## 获取源码

主分支已同步 Seesea 0.72（1542）的开发源码，改进全拼、简拼和分段候选排序，优化南看海主题、接收文件目录、传输记录分页和版本检查。正式版及其配套源码包仍为 0.72（1432）。旧包名用户请继续使用 0.71 迁移入口。

Windows 本地构建可使用 PowerShell 7.2 以上版本执行 `pwsh -File tools/release/build-local.ps1`。该入口不写入 Gradle 构建缓存，成功后校验并清理重复的资源副本。需要保留中间文件时添加 `-KeepCopies`。

[0.72 完整源码](https://github.com/lib123sis-lab/Seesea/releases/download/v0.72/Seesea-0.72-source.zip) 包含模型与词库。使用 Git 检出时请启用 Git LFS。签名和本地赞助配置由发布者单独提供。

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

需要 JDK 17。Android 工程使用 SDK 35、Build Tools 35.0.1 和 Python 3.11+。Windows 将 `./gradlew` 换为 `.\gradlew.bat`。网络受限时可下载 [0.72 构建源码快照](https://github.com/lib123sis-lab/Seesea/releases/download/v0.72/Seesea-0.72-source.zip)，其中已包含实际大文件。最新开发示例和协作文档见主分支。

[构建与测试](docs/RELEASE72.md) · [原生库来源](docs/native70/README.md) · [模型和资源清单](docs/assets70/README.md) · [上游项目](https://github.com/fcitx5-android/fcitx5-android) · [LICENSE](LICENSE)

公开工程使用随附的 30 个 ARM64 库。19 个上游基线有固定提交和归档校验，部分历史 JNI、拼音库的精确重建仍待验证。发布签名和个人赞助配置由发布者本地提供。

## 参与

欢迎用中文或英文提交 [问题](https://github.com/lib123sis-lab/Seesea/issues/new/choose)、[接入提案](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml) 或 [Pull Request](https://github.com/lib123sis-lab/Seesea/compare)。请用合成样例复现问题，避免公开私人输入记录。
