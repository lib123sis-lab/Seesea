<#
.SYNOPSIS
  真机冒烟脚本：安装 APK、拉起输入法设置、采集版本与截图，输出可存档的证据目录。

.DESCRIPTION
  这是「建议 137：真机回归脚本」的落地版本。它不做 UI 自动化点按（键盘/候选的坐标随设备与字号变化，
  盲目点击会产生假通过），只固化「可机器验证」的部分：
    1. adb 设备在线、系统版本、屏幕尺寸；
    2. APK 安装并读取 versionCode / versionName；
    3. 启动 MainActivity 并截图；
    4. 打印需要人工确认的四条链路清单（九键候选、语音、剪贴板互传、翻译）与检查点。

.PARAMETER Apk
  APK 路径，默认 app/build/outputs/apk/debug/org.fcitx.fcitx5.android-0.6.4-debug.apk

.PARAMETER OutDir
  证据输出目录，默认 docs/development-v058/iteration18/device-smoke/<时间戳>

.PARAMETER DryRun
  只打印将执行的命令，不连接设备。

.EXAMPLE
  pwsh tools/test/device_smoke.ps1 -DryRun
  pwsh tools/test/device_smoke.ps1 -Apk app/build/outputs/apk/debug/foo.apk
#>
param(
    [string]$Apk = "app/build/outputs/apk/debug/org.fcitx.fcitx5.android-0.6.4-debug.apk",
    [string]$OutDir = "",
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$repo = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$adbCandidates = @(
    (Join-Path $repo "..\android-sdk\platform-tools\adb.exe"),
    "adb"
)
$adb = $adbCandidates | Where-Object { $_ -eq "adb" -or (Test-Path $_) } | Select-Object -First 1
if (-not $OutDir) {
    $stamp = Get-Date -Format "yyyyMMdd-HHmmss"
    $OutDir = Join-Path $repo "docs\development-v058\iteration18\device-smoke\$stamp"
}

function Invoke-Step([string]$Label, [scriptblock]$Action) {
    Write-Host "==> $Label"
    if ($DryRun) { Write-Host "    (dry-run) $Action"; return $null }
    & $Action
}

Write-Host "adb        : $adb"
Write-Host "apk        : $Apk"
Write-Host "out dir    : $OutDir"
if (-not $DryRun) { New-Item -ItemType Directory -Force -Path $OutDir | Out-Null }

Invoke-Step "adb version" { & $adb version | Select-Object -First 2 }
$devices = Invoke-Step "adb devices" { & $adb devices }
if (-not $DryRun) {
    $online = ($devices | Select-String "device$").Count
    if ($online -lt 1) {
        Write-Warning "没有在线设备：请先 adb connect <ip:port> 或用 USB 连接。"
        exit 2
    }
    & $adb shell getprop ro.product.model | Tee-Object -FilePath (Join-Path $OutDir "device-model.txt")
    & $adb shell getprop ro.build.version.release | Tee-Object -FilePath (Join-Path $OutDir "android-version.txt")
    & $adb shell wm size | Tee-Object -FilePath (Join-Path $OutDir "display-size.txt")
}

Invoke-Step "install" { & $adb install -r $Apk }
$pkg = "org.fcitx.fcitx5.android.debug"
$dump = Invoke-Step "package info" { & $adb shell dumpsys package $pkg | Select-String "versionCode=|versionName=" }
if (-not $DryRun) { $dump | Set-Content (Join-Path $OutDir "package.txt") }

Invoke-Step "launch MainActivity" { & $adb shell am start -n "$pkg/org.fcitx.fcitx5.android.ui.main.MainActivity" }
Start-Sleep -Seconds 2
if (-not $DryRun) {
    & $adb shell screencap -p /sdcard/device-smoke.png
    & $adb pull /sdcard/device-smoke.png (Join-Path $OutDir "home.png") | Out-Null
    & $adb shell rm /sdcard/device-smoke.png
}

$checklist = @(
    "[ ] 九键候选：设置-搜索框输入 5259，候选行应出现「可不可以/凌晨旧戏」，主栏只剩 角色/剪贴板/工具箱",
    "[ ] 键盘工具箱：点主栏「更多」应弹出 输入/工具/外观 三组入口，逐项打开不崩溃",
    "[ ] 语音：按住录音说一句中文，3 秒内出现草稿，失败时有「重试/复制草稿」",
    "[ ] 剪贴板互传：与另一台设备配对后发送文本，双方粘贴一致",
    "[ ] 翻译：打开翻译窗口，输入中文后点译文应插入输入框（或在失败时给出明确提示）"
)
$checklistPath = Join-Path $OutDir "CHECKLIST.md"
if (-not $DryRun) {
    "# 真机冒烟清单（$(Get-Date -Format o)）`n" | Set-Content $checklistPath
    $checklist | Add-Content $checklistPath
}
$checklist | ForEach-Object { Write-Host "   $_" }
Write-Host ""
if ($DryRun) { Write-Host "dry-run 完成（未连接设备）。" } else { Write-Host "证据目录：$OutDir" }
exit 0
