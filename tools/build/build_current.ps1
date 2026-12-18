# SPDX-License-Identifier: LGPL-2.1-or-later
<# Build the real precompiled-native Android app; never installs or uploads it. #>
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$SdkRoot,
    [Parameter(Mandatory)][string]$JdkRoot,
    [string]$Gradle = '',
    [string]$Git = 'git',
    [string]$EvidenceDirectory = '',
    [switch]$PreflightOnly
)
$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$SdkRoot = (Resolve-Path -LiteralPath $SdkRoot).Path
$JdkRoot = (Resolve-Path -LiteralPath $JdkRoot).Path
foreach ($required in @(
    (Join-Path $SdkRoot 'platforms/android-35/android.jar'),
    (Join-Path $SdkRoot 'build-tools/35.0.1/aapt.exe'),
    (Join-Path $SdkRoot 'build-tools/35.0.1/apksigner.bat'),
    (Join-Path $JdkRoot 'bin/java.exe'),
    (Join-Path $JdkRoot 'bin/javac.exe')
)) {
    if (!(Test-Path -LiteralPath $required -PathType Leaf)) { throw "Missing build dependency: $required" }
}
if (!$Gradle) { $Gradle = Join-Path $repoRoot 'gradlew.bat' }
if (!(Test-Path -LiteralPath $Gradle -PathType Leaf)) { throw "Missing Gradle executable: $Gradle" }
$commit = (& $Git -C $repoRoot rev-parse HEAD).Trim()
if ($LASTEXITCODE -ne 0) { throw 'Cannot identify source commit' }
$dirty = @(& $Git -C $repoRoot status --porcelain)
if ($LASTEXITCODE -ne 0) { throw 'Cannot identify worktree status' }
$properties = Get-Content -LiteralPath (Join-Path $repoRoot 'gradle.properties')
$version = ($properties | Where-Object { $_ -match '^buildVersionName=' }) -replace '^buildVersionName=', ''
if (!$version -or @($version).Count -ne 1) { throw 'Expected one buildVersionName in gradle.properties' }
if ($PreflightOnly) {
    Write-Output "Preflight passed: source=$commit version=$version SDK35 BuildTools35.0.1; dirty=$($dirty.Count -gt 0)"
    return
}
if (!$EvidenceDirectory) { $EvidenceDirectory = Join-Path $repoRoot ('work/build-' + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
New-Item -ItemType Directory -Path $EvidenceDirectory -Force | Out-Null
$EvidenceDirectory = (Resolve-Path -LiteralPath $EvidenceDirectory).Path
$oldJava = $env:JAVA_HOME
$oldSdk = $env:ANDROID_HOME
$oldSdkRoot = $env:ANDROID_SDK_ROOT
$oldPath = $env:PATH
$started = [DateTimeOffset]::Now
$buildHash = $commit + $(if ($dirty.Count) { '-dirty' } else { '' })
$arguments = @(':app:testDebugUnitTest', ':app:assembleDebug', '--no-daemon', '--stacktrace', '--console=plain', '--max-workers=2',
    "-PbuildCommitHash=$buildHash", "-PbuildTimestamp=$($started.ToUnixTimeMilliseconds())", "-PbuildVersionName=$version")
$exitCode = -1
try {
    $env:JAVA_HOME = $JdkRoot
    $env:ANDROID_HOME = $SdkRoot
    $env:ANDROID_SDK_ROOT = $SdkRoot
    $env:PATH = (Join-Path $JdkRoot 'bin') + ';' + $oldPath
    Push-Location $repoRoot
    try {
        & $Gradle @arguments *> (Join-Path $EvidenceDirectory 'gradle.log')
        $exitCode = $LASTEXITCODE
    } finally { Pop-Location }
    $afterChanges = @(& $Git -C $repoRoot status --porcelain)
    if ($LASTEXITCODE -ne 0) { throw 'Cannot verify source status after build' }
    $afterCommit = (& $Git -C $repoRoot rev-parse HEAD).Trim()
    if ($LASTEXITCODE -ne 0) { throw 'Cannot verify source commit after build' }
    $sourceChangedDuringBuild = ($afterChanges.Count -gt 0 -or $afterCommit -ne $commit)
    if ($sourceChangedDuringBuild) { $exitCode = 1 }
    $artifacts = @()
    # Failed builds must never present a stale APK as a new successful output.
    if ($exitCode -eq 0) {
        $artifacts = @(Get-ChildItem -LiteralPath (Join-Path $repoRoot 'app/build/outputs/apk/debug') -Filter '*.apk' |
            ForEach-Object { @{ path = $_.FullName; bytes = $_.Length; sha256 = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLower() } })
        if (!$artifacts.Count) { $exitCode = 1 }
    }
    @{
        sourceCommit = $commit; sourceDirty = ($dirty.Count -gt 0); worktreeStatus = $dirty
        sourceChangedDuringBuild = $sourceChangedDuringBuild; postBuildStatus = $afterChanges
        versionName = $version; started = $started.ToString('o'); ended = [DateTimeOffset]::Now.ToString('o')
        exitCode = $exitCode; gradle = $Gradle; arguments = $arguments; sdk = $SdkRoot; jdk = $JdkRoot
        artifacts = $artifacts; installation = 'not performed'; originalSignatureCompatibility = 'not established'
    } | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $EvidenceDirectory 'result.json') -Encoding utf8
    Get-Content -LiteralPath (Join-Path $EvidenceDirectory 'gradle.log') -Tail 30
    if ($exitCode -ne 0) { throw "Build/test failed (exit $exitCode); evidence: $EvidenceDirectory" }
} finally {
    $env:JAVA_HOME = $oldJava
    $env:ANDROID_HOME = $oldSdk
    $env:ANDROID_SDK_ROOT = $oldSdkRoot
    $env:PATH = $oldPath
}
