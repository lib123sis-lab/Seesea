# Windows 独立 EXE

本项目直接编译现有 LocalSend 客户端、ClientForm 与原生 STA 入口。发布为 Windows10/11 x64 自带 .NET8 运行时的单文件 EXE，使用者无需安装 PowerShell/.NET，不是 MSI/MSIX 安装器。

## 使用

下载私人 Release 的 `.exe` 并双击。启动即启用 LocalSend 互传，没有启用/暂停开关；旧配置里的同步开关字段会被忽略，不会把功能关掉。默认状态路径与脚本客户端一致：`%LOCALAPPDATA%\PenguinClipboardSync\state`。两者不可同时运行，文件锁会阻止第二实例；请先正常关闭旧客户端。

同一局域网内自动发现手机与电脑；首次向新设备发送时由接收端确认设备。不自动改防火墙、不默认注册开机启动（可在界面勾选）、不申请管理员权限。

“本机剪贴板”可查看当前文字或图片。首次打开此页后，客户端在本次运行期间记录最多 42 条本机剪贴板预览；退出客户端即清空，不读取打开页面之前的历史，不改变互传状态。图片使用缩略图，超长文字仅截短显示；“清空记录”不修改系统剪贴板。

EXE当前没有Authenticode代码签名，不能称作商业签名安装器。单文件依照微软发布机制解包必要原生库到本机临时目录，不需要用户手工携带DLL。

## 可重复构建

从官方发布元数据取得SDK8.0.426并核验SHA512；SDK保存在任务专用目录，不要求系统安装。运行：

```powershell
pwsh -NoProfile -File tools/build/publish_windows_client.ps1 -Dotnet <SDK目录>/dotnet.exe -OutputDirectory <新的输出目录> -EvidenceDirectory <新的日志目录> -ToolCache <缓存目录>
```

要求干净已提交源码；锁定包、SDK/运行时版本并验证BC摘要，检查唯一EXE、AMD64 PE、版本与源码戳。输出/evidence必须在源码目录外，已有检查点不覆盖。licenses/及原LGPL/BC声明嵌入EXE。单文件自带运行时规范：https://learn.microsoft.com/en-us/dotnet/core/deploying/single-file/overview

## 验证边界

`tests/test_standalone_exe.ps1 -Executable <exe> -StateDirectory <新的合成目录>` 实际启动/正常关闭原生窗口两次，检查启动即启用、接收文件夹与托盘入口、脚本格式身份迁移及DPAPI重开。子进程PATH不含PowerShell，DOTNET_ROOT指向不存在目录，检查随包原生依赖解包；不读取用户剪贴板，不接触现有状态目录以外的数据。

协议及两端互传沿用同一生产源码和已有真实TCP回归；以上启动测试不代表真实Windows系统剪贴板、手机热点、设备六方向传播、安装器或耗电全部验收。首次向新设备发送时由接收端确认。APK432保持原样，不因Windows打包重复构建Android。
