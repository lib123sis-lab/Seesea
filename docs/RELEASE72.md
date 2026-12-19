# Seesea 0.72（1432）

使用 JDK 17、Android SDK 35、Build Tools 35.0.1 和 Python 3.11 以上。Git 检出后执行 `git lfs pull`，也可下载 Release 中的完整源码附件。

```sh
python tools/assets70/audit.py
./gradlew :lib:lexicon:test :app:testDebugUnitTest :app:assembleRelease
python tools/release/verify_runtime.py app/build/outputs/apk/release/seesea.ime-0.72-release-unsigned.apk
```

Windows 使用 gradlew.bat。签名材料不在仓库内。签名 APK 的版本、包名、签名和内置简介可用 `tools/release/publish-seesea.ps1 -Apk ./Seesea-0.72-arm64-v8a.apk` 在本地验证。

## 迁移和发布

- `v0.71` 使用原包名和签名，作为 Latest 服务仅识别该接口的旧版。0.71 固定查询 `v0.72` 并校验 1432 构建，保留这两个标签和安装包。
- `v0.72` 是独立应用 seesea.ime 的首个正式版。启用后手动导入旧版 ZIP，确认恢复成功后再移除旧应用。此前安装过独立包名预览版的用户可直接更新。
- 此后增加构建号并同步 gradle.properties、Versions.kt 和 app/src/main/assets/release-notes.txt。公开测试包使用 Release 签名和配置，正式发布可提升同一构建。其余版本保持 latest=false。官网 site/build.py 单独指定正式标签和源码附件。
- 上游源码和九键 JVM 模块沿用 0.70 附件。早期构建细节见 [历史文档](RELEASE70.md)。
