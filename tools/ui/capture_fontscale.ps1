# SPDX-License-Identifier: LGPL-2.1-or-later
<#
AES-4 large-font layout regression baseline.

Sets the device system font scale to each requested value, restarts the app and
captures the same fixed page set for every scale into
docs/development-v058/iteration18/hardening-20261114/fontscale-baseline/.
The original font scale is restored in a finally block.

Requires a device with the debug APK installed (org.fcitx.fcitx5.android.debug)
and adb available on PATH, via -Adb, or through ANDROID_HOME/ANDROID_SDK_ROOT.
Exit codes: 0 baseline captured, 2 adb missing, 3 no online device.

Example:
  pwsh -File tools/ui/capture_fontscale.ps1
  pwsh -File tools/ui/capture_fontscale.ps1 -Serial emulator-5554 -Scales 1.3,2.0
#>
[CmdletBinding()]
param(
    [string]$Adb = '',
    [string]$Serial = '',
    [string[]]$Scales = @('1.3', '2.0'),
    [string]$Package = 'org.fcitx.fcitx5.android.debug',
    [string]$OutputDirectory = '',
    [int]$WaitSeconds = 3,
    [switch]$DryRun
)
$ErrorActionPreference = 'Stop'

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
if (!$OutputDirectory) {
    $OutputDirectory = Join-Path $repoRoot 'docs/development-v058/iteration18/hardening-20261114/fontscale-baseline'
}
$OutputDirectory = [System.IO.Path]::GetFullPath($OutputDirectory)

# Pages are launched by component name so no UI automation is needed.
$pages = @(
    @{ Name = 'main'; Activity = '.ui.main.MainActivity' },
    @{ Name = 'theme'; Activity = '.ui.main.settings.theme.CustomThemeActivity' },
    @{ Name = 'log'; Activity = '.ui.main.LogActivity' },
    @{ Name = 'translation-settings'; Activity = '.input.translation.TranslationSettingsActivity' },
    @{ Name = 'clipboard-edit'; Activity = '.ui.main.ClipboardEditActivity' }
)

function Resolve-Adb {
    param([string]$Explicit)
    if ($Explicit) {
        if (!(Test-Path -LiteralPath $Explicit -PathType Leaf)) { throw "adb not found: $Explicit" }
        return (Resolve-Path -LiteralPath $Explicit).Path
    }
    $candidates = [System.Collections.Generic.List[string]]::new()
    $onPath = Get-Command adb -ErrorAction SilentlyContinue
    if ($onPath) { $candidates.Add($onPath.Source) }
    foreach ($root in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)) {
        if ($root) {
            $candidates.Add((Join-Path $root 'platform-tools/adb.exe'))
            $candidates.Add((Join-Path $root 'platform-tools/adb'))
        }
    }
    foreach ($candidate in $candidates) {
        if ($candidate -and (Test-Path -LiteralPath $candidate -PathType Leaf)) {
            return (Resolve-Path -LiteralPath $candidate).Path
        }
    }
    return $null
}

foreach ($scale in $Scales) {
    $parsed = 0.0
    if (![double]::TryParse($scale, [ref]$parsed) -or $parsed -le 0) {
        throw "Invalid font scale: $scale"
    }
}

$Adb = Resolve-Adb -Explicit $Adb
if ($DryRun) {
    Write-Output "adb: $(if ($Adb) { $Adb } else { 'not found (device run will exit 2)' })"
    Write-Output "output: $OutputDirectory"
    Write-Output "package: $Package"
    Write-Output "scales: $($Scales -join ', ')"
    foreach ($page in $pages) { Write-Output "page: $($page.Name) -> $Package/$($page.Activity)" }
    Write-Output 'dry run only; no device was touched.'
    exit 0
}
if (!$Adb) {
    Write-Output 'adb not found (PATH, ANDROID_HOME, ANDROID_SDK_ROOT and -Adb are all empty).'
    Write-Output 'Install platform-tools or pass -Adb <path to adb>, then rerun.'
    exit 2
}

$adbDeviceList = & $Adb devices
$onlineSerials = @($adbDeviceList | Select-Object -Skip 1 |
    Where-Object { $_ -match '^\S+\s+device$' } |
    ForEach-Object { ($_ -split '\s+')[0] })
if (!$onlineSerials) {
    Write-Output 'No online adb device. Connect a device, enable USB debugging and rerun.'
    exit 3
}
if ($Serial) {
    if ($onlineSerials -notcontains $Serial) { throw "Device '$Serial' is not online (online: $($onlineSerials -join ', '))" }
} elseif ($onlineSerials.Count -eq 1) {
    $Serial = $onlineSerials[0]
} else {
    throw "Several devices are online ($($onlineSerials -join ', ')); pass -Serial."
}

$adbArgs = @('-s', $Serial)
function Invoke-Adb {
    param([string[]]$Arguments)
    $output = & $Adb @adbArgs @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) { throw "adb $($Arguments -join ' ') failed: $output" }
    return (($output | Out-String).Trim())
}

function Read-Property {
    param([string]$Name)
    return (Invoke-Adb @('shell', 'getprop', $Name))
}

New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null

$originalScale = (Invoke-Adb @('shell', 'settings', 'get', 'system', 'font_scale'))
if (!$originalScale) { $originalScale = '1.0' }

$device = [ordered]@{
    serial = $Serial
    model = (Read-Property 'ro.product.model')
    android = (Read-Property 'ro.build.version.release')
    sdk = (Read-Property 'ro.build.version.sdk')
    abi = (Read-Property 'ro.product.cpu.abi')
    package = $Package
    originalFontScale = $originalScale
    capturedAt = (Get-Date -Format 'yyyy-MM-ddTHH:mm:ssK')
}
$deviceLines = $device.Keys | ForEach-Object { "$_=$($device[$_])" }
[System.IO.File]::WriteAllText(
    (Join-Path $OutputDirectory 'device.txt'),
    ($deviceLines -join "`n") + "`n",
    [System.Text.UTF8Encoding]::new($false))

$manifest = [System.Collections.Generic.List[string]]::new()
$manifest.Add('scale,page,activity,file,bytes')
Write-Output "Capturing font scale $($Scales -join '/') on $Serial ($($device.model), Android $($device.android))"

try {
    foreach ($scale in $Scales) {
        $scaleDirectory = Join-Path $OutputDirectory ("fontscale-$scale")
        New-Item -ItemType Directory -Path $scaleDirectory -Force | Out-Null
        Invoke-Adb @('shell', 'settings', 'put', 'system', 'font_scale', $scale) | Out-Null
        Start-Sleep -Seconds 2

        foreach ($page in $pages) {
            $component = "$Package/$($page.Activity)"
            Invoke-Adb @('shell', 'am', 'force-stop', $Package) | Out-Null
            Invoke-Adb @('shell', 'am', 'start', '-W', '-n', $component) | Out-Null
            Start-Sleep -Seconds $WaitSeconds

            $remote = "/sdcard/fontscale-$scale-$($page.Name).png"
            Invoke-Adb @('shell', 'screencap', '-p', $remote) | Out-Null
            $local = Join-Path $scaleDirectory ("$($page.Name).png")
            Invoke-Adb @('pull', $remote, $local) | Out-Null
            Invoke-Adb @('shell', 'rm', '-f', $remote) | Out-Null
            $bytes = (Get-Item -LiteralPath $local).Length
            $manifest.Add("$scale,$($page.Name),$($page.Activity),fontscale-$scale/$($page.Name).png,$bytes")
            Write-Output "  captured fontscale-$scale/$($page.Name).png ($bytes bytes)"
        }
    }
} finally {
    Invoke-Adb @('shell', 'settings', 'put', 'system', 'font_scale', $originalScale) | Out-Null
    Invoke-Adb @('shell', 'am', 'force-stop', $Package) | Out-Null
    Write-Output "Restored font_scale=$originalScale"
}

[System.IO.File]::WriteAllText(
    (Join-Path $OutputDirectory 'manifest.csv'),
    ($manifest -join "`n") + "`n",
    [System.Text.UTF8Encoding]::new($false))
Write-Output "Baseline written to $OutputDirectory"
Write-Output 'See README.md beside the screenshots for the manual IME-panel capture step.'
