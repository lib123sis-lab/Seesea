# 参与 Seesea

可以直接修复一个可复现的问题，也可以在 [Discussions](https://github.com/lib123sis-lab/Seesea/discussions) 分享接入经验、设计草图或使用建议。需要跟踪的改动请在 [Issues](https://github.com/lib123sis-lab/Seesea/issues/new/choose) 建立具体案例。

1. Fork 仓库，从 main 新建分支。安装 Git LFS 并确认大文件已经下载。
2. 每个 PR 处理一个问题。候选排序请给出键盘布局、输入序列、选择步骤、实际与期望结果，同时检查同码词。视觉改动附浅色和深色截图。
3. 修改逻辑时加入最小回归用例。使用虚构内容，勿上传个人词典、剪贴板、语音原件、签名密钥、账号凭据或支付配置。
4. 按影响范围运行测试，并在 PR 中列出已测设备、命令及未覆盖情况。涉及 JNI、反射和监听器的改动需要额外验证压缩后的 Release。
5. 提交到自己的分支并向 main 发起 PR。先用草稿 PR 讨论接口也可以。

## 常用命令

```sh
./gradlew -I examples/candidates/run.gradle :lib:lexicon:runExample :lib:lexicon:test
./gradlew :app:testDebugUnitTest :app:assembleRelease
python tools/assets70/audit.py
python tools/native70/audit.py
```

[接口约定](docs/INTEGRATION.md) · [构建与模拟器验收](docs/RELEASE70.md)

## 评审关注点

- 退格、切换输入方式和切换应用时，旧候选或异步输出能否错误提交。
- 输入路径是否引入主线程 I/O、无界缓存、重复初始化或每帧对象分配。
- 离线功能是否仍可在断网状态使用，新增联网能力是否需要用户明确触发。
- 词库变更能否从源表复现，新增测试是否覆盖同码歧义和个人固定词。
- 报告安全问题时请使用仓库 Security 页面提供的私密报告入口。
