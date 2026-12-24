# Seesea

[观看两分钟认识 Seesea](https://lib123sis-lab.github.io/Seesea/Seesea-0.76.mp4) · [支持开发者](https://lib123sis-lab.github.io/Seesea/support.html)

**[⚡ 官网加速下载](https://lib123sis-lab.github.io/Seesea/#download)　·　[最新正式版 0.78（1682）](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.78-1682)　·　[0.70 用户迁移](https://lib123sis-lab.github.io/Seesea/#migration)**

> 国内用户请优先使用官网。支持并行下载、备用线路和分段校验。GitHub Latest 指向 0.78 正式版。

适用于 Android 的中文输入法，基于 Fcitx5 for Android。拼音、手写、语音识别和翻译在本机运行。开启多端互联后，可以在局域网内手动选择设备发送文件或剪贴板内容。

Android APK 1658.29 MB（1,658,290,049 字节） · Windows EXE 79.72 MB（79,717,326 字节）

| 下载方式 | Android 6+ · ARM64 | Windows 10 / 11 · x64 |
|---|---|---|
| GitHub 原站 | [下载 APK](https://github.com/lib123sis-lab/Seesea/releases/download/v0.78-1682/Seesea-0.78-arm64-v8a.apk) | [下载 EXE](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 国内备用镜像（第三方代理） | [APK 镜像](https://gh-proxy.org/https://github.com/lib123sis-lab/Seesea/releases/download/v0.78-1682/Seesea-0.78-arm64-v8a.apk) | [EXE 镜像](https://gh-proxy.org/https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/download/v0.78/Seesea-Windows-x64.exe) |
| 官网提速下载 | [APK 并行下载](https://lib123sis-lab.github.io/Seesea/#download) | [EXE 并行下载](https://lib123sis-lab.github.io/Seesea/#windows) |

Windows EXE 可与 Android 手机和平板双向互传剪贴板内容和文件。将设备连到同一局域网，在两端开启多端互联，选择附近设备发送，并在接收端确认。

三条线路对应同一个正式版 APK。支持并行下载的浏览器会自动分段校验。使用第三方镜像后，请核对 [SHA-256](https://lib123sis-lab.github.io/Seesea/SHA256SUMS.txt)。

[发布说明与校验值](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.78-1682) · [开发接入](docs/INTEGRATION.md) · [贡献指南](CONTRIBUTING.md) · [讨论与建议](https://github.com/lib123sis-lab/Seesea/discussions)

## 0.78（1682）正式版与旧版迁移

### 0.78 更新（1682）

- 新增 MiSans 和 HarmonyOS Sans，支持连续调节字号、自定义文字颜色和一键恢复默认。候选与联想页同步预览字体、字号和颜色。
- 修复普通与液态玻璃模式下数字行缺少键面的问题。九键和二十六键点按 ?123 直接打开小数字键盘。
- 空格上滑可直接唤起语音。改善全拼、简拼和九键候选排序，主动选词一次进入候选栏，两次升至首位。
- 修复部分候选栏背景导致备份失败的问题。备份导入、导出和附近设备接收目录优先打开已选文件夹，默认使用 Download/Seesea。
- 统一振动、声音、剪贴板和主题设置中的文字颜色，提高提示与当前值的可读性。

[数据使用声明](DATA-RIGHTS.md) · 独立评测数据采用 MITNC 1.0。Seesea 禁止 Anthropic 及其关联企业使用 Seesea 有权保留的数据。软件和第三方资源沿用各自许可。

已安装 0.72、0.74、0.76 或 0.78（1672） 的用户可在「关于 → 检查更新」升级至 0.78（1682）。匹配原安装包时优先增量下载，校验失败时回退到完整 APK。建议使用 Wi-Fi。

正式版使用独立包名 `seesea.ime`。0.70 正式版请手动下载 [0.71 迁移版](https://github.com/lib123sis-lab/Seesea/releases/tag/v0.71)。覆盖安装后先将 ZIP 导出到下载目录，再检查更新获取独立应用 0.72，再从 0.72 更新至 0.78。保留旧版直到导入和核对完成。调试版用户请直接导出 ZIP，安装 0.78 后手动导入。

## 安装

Android 6.0 及以上，ARM64。完整安装包 1647.16 MB，内置离线模型。安装后在系统输入法设置中启用并选择 Seesea。开发包使用独立的 `.debug` 包名，迁移前请先导出备份，确认数据已恢复后再移除旧应用。

## 从一个小功能开始

| 你想做什么 | 从这里开始 |
|---|---|
| 给自己的应用加九键拼音消歧 | [可独立运行的示例](examples/candidates/CandidateExample.kt) · [JVM 模块](lib/lexicon) |
| 改善某个词的候选排序 | [词库生成](tools/lexicon/SEESEA_LEXICON.md) · [提交可复现的输入样例](https://github.com/lib123sis-lab/Seesea/issues/new?template=candidate.yml) |
| 接入本地引擎、手写、语音或翻译 | [接口索引和生命周期](docs/INTEGRATION.md) |
| 研究局域网传输 | [Android 实现](app/src/main/java/org/fcitx/fcitx5/android/data/localsend) · [Windows 实现](desktop/clipboard-sync) · [互测记录](docs/interop70.md) |
| 修改主题和动画 | [主题实现](app/src/main/java/org/fcitx/fcitx5/android/data/theme) · [天体运动资料](docs/celestial-motion.md) |

## 获取源码

0.78（1682）的完整源码包和代码阅读包随正式版发布。旧包名用户请继续使用 0.71 迁移入口。

Windows 本地构建可使用 PowerShell 7.2 以上版本执行 `pwsh -File tools/release/build-local.ps1`。该入口不写入 Gradle 构建缓存，成功后校验并清理重复的资源副本。需要保留中间文件时添加 `-KeepCopies`。

[0.78 完整源码](https://github.com/lib123sis-lab/Seesea/releases/download/v0.78-1682/Seesea-0.78-source.zip) 包含模型与词库。使用 Git 检出时请启用 Git LFS。签名和本地赞助配置由发布者单独提供。

```sh
git lfs install
git clone https://github.com/lib123sis-lab/Seesea.git
cd Seesea
git lfs pull
chmod +x gradlew
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample
```

若检出后大文件仍是 Git LFS 指针，可在工程根目录运行 `python tools/release/restore_snapshot_assets.py Seesea-0.78-source.zip`，也可以直接解压完整源码包。

需要 JDK 17。Android 工程使用 SDK 35、Build Tools 35.0.1 和 Python 3.11+。Windows 将 `./gradlew` 换为 `.\gradlew.bat`。网络受限时可下载 [0.78 构建源码快照](https://github.com/lib123sis-lab/Seesea/releases/download/v0.78-1682/Seesea-0.78-source.zip)，其中已包含实际大文件。最新开发示例和协作文档见主分支。

[构建与测试](docs/RELEASE72.md) · [原生库来源](docs/native70/README.md) · [模型和资源清单](docs/assets70/README.md) · [上游项目](https://github.com/fcitx5-android/fcitx5-android) · [LICENSE](LICENSE)

公开工程使用随附的 31 个 ARM64 库。19 个上游基线有固定提交和归档校验，部分历史 JNI、拼音库的精确重建仍待验证。发布签名和个人赞助配置由发布者本地提供。

## 参与

欢迎用中文或英文提交 [问题](https://github.com/lib123sis-lab/Seesea/issues/new/choose)、[接入提案](https://github.com/lib123sis-lab/Seesea/issues/new?template=integration.yml) 或 [Pull Request](https://github.com/lib123sis-lab/Seesea/compare)。请用合成样例复现问题，避免公开私人输入记录。
