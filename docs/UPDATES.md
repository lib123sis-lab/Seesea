# Seesea 单一安装包和更新分发

每次 Android 发布只有一个面向用户的 APK。离线翻译、语音、手写和词库随包提供。补丁只负责重建完全相同的签名 APK，不能单独安装。保留历史最新版入口 v0.71，供原包名的 0.70 使用。v0.71 固定查找 v0.72（1432），两者均需保留。

## 制作更新

1. 增加版本和构建号，更新 app/src/main/assets/release-notes.txt。测试、签名和本机校验见 [发布指南](RELEASE72.md)。
2. 从可信归档取上一次签名的正式 APK。执行以下命令，两个 APK 路径分别为本次签名包和用作增量基准的旧包。

```powershell
$sha = python tools/release/update_plan.py $apk $artifacts $previous
./tools/release/sign-plan.ps1 -Plan "$artifacts/$sha.json"
```

3. 上传 APK、同目录的 .plan 和对应 .delta 到同一 GitHub Release。将 .plan 同步至 site/updates/，在 site/parts.json 为官网添加 4 MiB 分段 SHA-256。不要上传私钥或本机密码文件。Android 的签名清单包含按 1 MiB 划分的摘要、目标和基准摘要、补丁大小及可选下载路由。补丁文件名包含两个摘要。按 SSD1 格式重建时，解压 gzip 并读取大端序记录，复用旧 APK 的已压缩数据，逐字节还原原签名。任何失败都可回退到整包。
4. 新版发布说明在版本小节前保留官网入口，版本小节使用 `### 版本 更新（构建号）`。确认源码、校验清单和镜像齐全，再从 main 部署 Pages。首个增量更新器需完整安装一次。中断下载可通过检查更新继续，缓存保留约一天。

## 同步 GitHub 和官网

正式发布前先在本地修改 README 的原站、国内备用镜像和官网提速入口。原站与第三方镜像须使用相同的 APK 和 EXE 文件名及标签。Windows 客户端独立发版，更新时一并修改 EXE 链接和分段清单。发布脚本读取这两个入口并生成 GitHub Release 下载说明。每版只上传一个 APK。

上传完整附件后，执行 `python site/build.py --check-routes`。官网从 README 读取两个版本标签。如设置了 SEESEA_STABLE_TAG，它必须与 README 一致。构建核对 GitHub 文件、签名清单摘要、分段清单和 README 链接。额外的线路检查会对每条镜像分别请求 APK、EXE 首个 4 MiB，验证 HTTP 206、跨域响应头及分段 SHA-256。首段通过仅说明当前网络下该段可用。

将 README 与 site 变更一起推送到 main，确认 Pages 部署成功。核对官网 [下载清单](https://lib123sis-lab.github.io/Seesea/downloads.json) 中的地址、长度与 SHA-256 均与 GitHub Release 一致，检查两个提速按钮和手动镜像。第三方代理的可用性受地区和时段影响。

## 自有镜像（可选，默认关闭）

本仓库不自动购买或创建资源。已有 HTTPS 对象存储和域名时，可使用 S3 兼容接口。为机密设置 SEESEA_S3_KEY 和 SEESEA_S3_SECRET，限制为目标桶 assets/ 前缀的上传、读取和分段上传权限。不要授予删除或管理桶的权限。仓库变量 S3_ENDPOINT、S3_BUCKET 和 S3_REGION 分别配置服务地址、桶和区域。核对流量计费与域名要求后，再自行启用 SEESEA_MIRROR_ENABLED=1。工作流仅同步发布附件，不涉及用户资料。

先手动触发 Sync download mirror，确认对象长度、摘要及 HTTP 206。自有域名需允许跨域 GET、Range 请求，并暴露 Content-Range。对同名替换的文件刷新 CDN 缓存。检查完成后设置 SEESEA_CDN 为 https://你的域名/assets/，重新部署 Pages。给更新清单生成命令追加 --route https://你的域名/assets/ 后重新签名即可让应用使用该线路。可重复指定 --route。移除路由也要重新签名。关闭同步时清除变量，保留 GitHub 原站回退。
