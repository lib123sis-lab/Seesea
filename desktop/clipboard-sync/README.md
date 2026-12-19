# 企鹅互联 · Windows 端（LocalSend-only 单屏版，0.70）

手机与 Windows 请同时升级。文字使用 Seesea 的 HTTPS `/api/localsend/v2/text` 扩展，
较早的接收端可能无法处理。仅识别为 iPhone 时，剪贴板文字以 UTF-8 TXT 文件发送。

## 界面

- **附近设备**显示同一局域网内可接收内容的设备。选择设备后可发送文字或文件，图片归入文件。
- **最近记录**支持搜索、复制和删除。删除发件记录会保留源文件，删除接收文件需要确认。
- **本机设置**可切换外观、开机启动、关闭窗口时最小化到托盘、暂停附近发现和传输。

关闭窗口默认收进托盘。切换页面或收进托盘后仍可接收请求。退出程序请使用托盘菜单。

## 传输与文件位置

- 端口：`53317`（TCP/UDP，LocalSend 默认端口；防火墙需放行）。
- 接收目录：`%USERPROFILE%\Desktop\企鹅互联\接收文件\yyyy-MM-dd\`，收到的文件按日期归档。
- 日志：`%TEMP%\penguin-localsend.log`。
- 状态目录：`%LOCALAPPDATA%\PenguinClipboardSync\state`（LocalSend 证书与信任记录）。
- 文字和文件都要先确认接收。文字上限为 256 KiB（UTF-8），写入系统剪贴板成功后回复确认。

## 构建与发布

### Windows 固定下载地址

[下载最新版 Windows x64](https://github.com/lib123sis-lab/penguin-clipboard-sync/releases/latest/download/Seesea-Windows-x64.exe)

每次发布均上传名为 `Seesea-Windows-x64.exe` 的单文件客户端，核对 GitHub 资产的 SHA-256 和文件长度后再设为 Latest。如果保留带版本号的地址，两份文件应具有相同摘要。手机点击下载时优先解析固定文件名，也兼容旧版带版本号的文件名。替换同一标签的文件时同步更新 Android 的限流备用摘要。


仅支持 Windows 10/11 + .NET 8 SDK（离线也可构建）：

```powershell
$tt = '<toolchain>\dotnet-8.0.426'
$env:DOTNET_CLI_HOME = '<toolchain>\cli-home'
$env:DOTNET_ROOT = $tt
$env:NUGET_PACKAGES = "$env:USERPROFILE\.nuget\packages"
$env:JAVA_HOME = $null

cd desktop\clipboard-sync\standalone
& "$tt\dotnet.exe" restore .\PenguinClipboardSync.csproj --packages $env:NUGET_PACKAGES -p:RestoreSources= -p:NuGetAudit=false
& "$tt\dotnet.exe" build .\PenguinClipboardSync.csproj -c Release --no-restore -p:NuGetAudit=false
& "$tt\dotnet.exe" publish .\PenguinClipboardSync.csproj -c Release -p:NuGetAudit=false --no-restore -o ..\dist\single
```

发布产物是自包含单文件 `dist\single\PenguinClipboardSync.exe`（无需安装 .NET）。
把它复制到桌面「企鹅互联」即可运行。

## 源码结构

- `standalone/Program.cs`：入口、单实例、`--state-dir` / `--name` / `--hidden`。
- `src/ClientForm.cs`、`src/DesktopView.cs`：整窗 UI（两页、卡片、自绘按钮/分页、剪贴板历史）。
- `standalone/LocalSendRuntime.cs`：LocalSend 门面（设备列表、发送、接收目录、最近文件）。
- `standalone/TraySupport.cs`：托盘菜单。
- `standalone/PenguinArt.cs`、`DesktopSettings.cs`：企鹅形象、桌面设置。
- `src/LocalSend.cs`：LocalSend 协议实现（HTTPS 发现、收发文件与文本）。
- 资源：`adelie-penguin.png`（阿德利企鹅形象）、`SeeseaStanding.png`、`licenses/`。

## 边界

- 同一局域网（或手机热点）内使用；不做公网穿透。
- 文本与文件都经过 LocalSend 的 HTTPS 通道；接收端只信任已确认的设备。
- 剪贴板历史只保存在内存，退出即清空。
