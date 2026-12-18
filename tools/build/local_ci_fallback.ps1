# SPDX-License-Identifier: LGPL-2.1-or-later
<#
  Local Windows fallback when GitHub-hosted Actions minutes are exhausted.
  Builds only from a clean, fully materialized private checkout.
  No release, install, signing, telemetry or credential upload is performed.

  Example:
  pwsh -NoProfile -File tools/build/local_ci_fallback.ps1 -SdkRoot C:\Android\Sdk -JdkRoot C:\Java\jdk-17
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$SdkRoot,
    [Parameter(Mandatory)][string]$JdkRoot,
    [string]$Python = 'python',
    [string]$Git = 'git',
    [string]$Gradle = '',
    [string]$Dotnet = '',
    [string]$EvidenceDirectory = '',
    [switch]$HostOnly
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$SdkRoot = (Resolve-Path -LiteralPath $SdkRoot).Path
$JdkRoot = (Resolve-Path -LiteralPath $JdkRoot).Path
$started = [DateTimeOffset]::Now
if (-not $EvidenceDirectory) {
    $EvidenceDirectory = Join-Path $repo ('work/local-ci-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
}
New-Item -ItemType Directory -Path $EvidenceDirectory -Force | Out-Null
$EvidenceDirectory = (Resolve-Path -LiteralPath $EvidenceDirectory).Path
$oldLocation = (Get-Location).Path
$oldJava = $env:JAVA_HOME
$oldAndroid = $env:ANDROID_HOME
$oldSdkRoot = $env:ANDROID_SDK_ROOT
$oldPath = $env:PATH
$oldPythonUtf8 = $env:PYTHONUTF8
$sourceSha = ''
$completed = [System.Collections.Generic.List[string]]::new()
$notRun = [System.Collections.Generic.List[string]]::new()
$failedStep = ''
$result = 'failed'

function Invoke-Checked([string]$Name, [string]$Executable, [string[]]$Arguments) {
    $safeName = $Name -replace '[^a-zA-Z0-9_-]', '-'
    $log = Join-Path $EvidenceDirectory ($safeName + '.log')
    $script:failedStep = $Name
    Write-Host "[CHECK] $Name"
    & $Executable @Arguments *> $log
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) {
        Get-Content -LiteralPath $log -Tail 30 | Out-Host
        throw "$Name failed (exit $exitCode), see $log"
    }
    $script:completed.Add($Name)
}

try {
    Set-Location $repo
    if (-not (Get-Command $Python -ErrorAction SilentlyContinue)) { throw "Python not found: $Python" }
    if (-not (Get-Command $Git -ErrorAction SilentlyContinue)) { throw "Git not found: $Git" }
    $sourceSha = (& $Git -C $repo rev-parse HEAD).Trim()
    if ($LASTEXITCODE -ne 0 -or $sourceSha -notmatch '^[a-f0-9]{40}$') { throw 'Could not establish git source SHA' }
    $changes = @(& $Git -C $repo status --porcelain)
    if ($LASTEXITCODE -ne 0) { throw 'Could not read worktree status' }
    if (@($changes | Where-Object { $_ -and $_.Trim() }).Count -gt 0) {
        throw 'Worktree is dirty; commit or preserve changes before reproducible verification'
    }
    $env:JAVA_HOME = $JdkRoot
    $env:ANDROID_HOME = $SdkRoot
    $env:ANDROID_SDK_ROOT = $SdkRoot
    $env:PYTHONUTF8 = '1'
    $env:PATH = (Join-Path $JdkRoot 'bin') + ';' + $oldPath

    Invoke-Checked 'git-lfs-fsck' $Git @('lfs', 'fsck')
    Invoke-Checked 'source-and-asset-audit' $Python @('tools/ci/verify_source.py')
    Invoke-Checked 'descriptor-path-and-digest-tests' $Python @('tools/ci/test_audit_descriptor.py')
    Invoke-Checked 'settings-contracts' $Python @('tests/settings/test_settings_contracts.py')
    Invoke-Checked 'voice-control-layout-contracts' $Python @('tests/voice/test_voice_control_layout.py')
    Invoke-Checked 'keyboard-touch-routing-contracts' $Python @('tests/keyboard/test_touch_route_contracts.py')
    Invoke-Checked 'keyboard-responsive-viewport-contracts' $Python @('tests/keyboard/test_responsive_keyboard_contracts.py')
    Invoke-Checked 'tablet-ime-no-prediction-and-window-contracts' $Python @('tests/keyboard/test_tablet_ime_contracts.py')
    Invoke-Checked 'restore-native-startup-guard-contracts' $Python @('tests/backup/test_native_startup_guard_contract.py')
    Invoke-Checked 'pinned-clipboard-sql-regression' $Python @('tests/backup/test_pinned_clipboard_query.py')
    Invoke-Checked 'pinned-image-sql-regression' $Python @('tests/backup/test_pinned_image_index.py')
    Invoke-Checked 'lifecycle-and-native-pause-contracts' $Python @('-m', 'unittest', 'discover', '-s', 'tests/lifecycle', '-p', 'test_*.py')
    # Use an explicitly selected local Gradle distribution; do not download a compiler.
    if ($Gradle -and (Test-Path -LiteralPath $Gradle -PathType Leaf)) {
        $taskGradleLib = Join-Path (Split-Path (Split-Path $Gradle -Parent) -Parent) 'lib'
        if (Test-Path -LiteralPath $taskGradleLib -PathType Container) {
            Invoke-Checked 'toolbar-material-window-context-host' $Python @('tests/toolbar/run_material_context_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'character-scene-playback-host' $Python @('tests/theme/run_character_scene_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'unified-game-batch-recovery-host' $Python @('tests/dictionaries/run_game_batch_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'voice-pinyin-window-host' $Python @('tests/voice/run_pinyin_window_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'optional-tool-preferences-host' $Python @('tests/lifecycle/run_tool_preferences_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'optional-tool-window-gates-host' $Python @('tests/lifecycle/run_tool_windows_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'native-pause-and-idle-lifecycle-host' $Python @('tests/lifecycle/run_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'native-restore-connection-host' $Python @('tests/lifecycle/run_native_restore_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'personal-restore-adapter-host' $Python @('tests/backup/run_personal_restore_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'localsend-android-jvm-host' $Python @('tools/ci/run_localsend_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'keyboard-punctuation-adapter-host' $Python @('tests/keyboard/run_punctuation_adapter_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
            Invoke-Checked 'keyboard-commit-session-host' $Python @('tests/keyboard/run_commit_session_host_tests.py', '--gradle-lib', $taskGradleLib, '--java', (Join-Path $JdkRoot 'bin/java.exe'))
        } else { $notRun.Add('Kotlin host tests including LocalSend: selected Gradle lib directory missing') }
    } else { $notRun.Add('Kotlin host tests including LocalSend: explicit local Gradle distribution not supplied') }
    Invoke-Checked 'candidate-layer-audit-regressions' $Python @('tools/lexicon/tests/test_candidate_layers_audit.py')
    Invoke-Checked 'game-source-review-audit' $Python @('-m', 'unittest', 'discover', '-s', 'tools/lexicon/tests', '-p', 'test_audit_game_review.py')
    Invoke-Checked 'music-package-integrity-regression' $Python @('-m', 'unittest', 'discover', '-s', 'tools/lexicon/tests', '-p', 'test_audit_music_package.py')
    Invoke-Checked 'direct-chinese-model-admission-tests' $Python @('-m', 'unittest', 'discover', '-s', 'tools/translation/tests', '-p', 'test_evaluate_direct_zh_models.py')
    Invoke-Checked 'native-daily-report-contracts' $Python @('tools/lexicon/tests/test_daily_regression_reporting.py')
    Invoke-Checked 'native-repeat-ranking-gate' $Python @('-m', 'unittest', 'discover', '-s', 'tools/lexicon', '-p', 'test_repeat_ranking_gate.py')
    Invoke-Checked 'native-score-trace-validation' $Python @('-m', 'unittest', 'discover', '-s', 'tools/lexicon', '-p', 'test_score_trace_validation.py')
    Invoke-Checked 'bundled-handwriting-model-files' $Python @('tools/ci/run_handwriting_model_tests.py')
    Invoke-Checked 'signing-helper-offline-tests' $Python @('tools/build/test_sign_apk_helper.py')
    Invoke-Checked 'preview-finalizer-offline-tests' $Python @('tools/build/test_finalize_local_preview.py')
    Invoke-Checked 'java-host-regressions' $Python @('tools/ci/run_java_host_tests.py')
    # Capability omissions are recorded separately from a successful host process.
    Get-Content -LiteralPath (Join-Path $EvidenceDirectory 'java-host-regressions.log') |
        Where-Object { $_ -match '^SKIP ' } | ForEach-Object { $notRun.Add($_) }
    Invoke-Checked 'settings-search-host-regressions' $Python @('tools/ci/run_settings_search_tests.py')
    Invoke-Checked 'v056-java-host-regressions' $Python @('tools/ci/run_v056_host_tests.py')

    if (-not $Dotnet) {
        $dotnetCommand = Get-Command dotnet -ErrorAction SilentlyContinue
        if ($dotnetCommand) { $Dotnet = $dotnetCommand.Source }
    }
    if ($Dotnet -and (Get-Command pwsh -ErrorAction SilentlyContinue)) {
        Invoke-Checked 'localsend-windows-self-check' 'pwsh' @('-NoProfile', '-File', 'tools/ci/test_localsend_windows.ps1', '-Dotnet', $Dotnet, '-EvidenceDirectory', (Join-Path $EvidenceDirectory 'localsend-windows'))
    } else {
        $notRun.Add('Windows LocalSend build and self-check (requires .NET 8 and PowerShell 7)')
        Write-Warning 'Windows LocalSend self-check NOT RUN: .NET 8 or PowerShell 7 missing'
    }
    $notRun.Add('Android/Windows LocalSend real transport and physical devices')
    $notRun.Add('Historical FCITXLAN1 short-code / phone-hotspot relay protocol: removed from current app')
    $notRun.Add('Linux libime native 197 daily / 122 game candidate regressions (requires trusted Linux or WSL environment)')
    $notRun.Add('Physical Android keyboard / clipboard / backup and existing v0.5.6 signature compatibility')

    if (-not $HostOnly) {
        $script:failedStep = 'Android SDK/JDK preflight'
        & (Join-Path $repo 'tools/build/build_current.ps1') -SdkRoot $SdkRoot -JdkRoot $JdkRoot -Gradle $Gradle -Git $Git -PreflightOnly
        $script:completed.Add('Android SDK/JDK preflight')
        $script:failedStep = 'Gradle testDebugUnitTest and assembleDebug'
        $buildEvidence = Join-Path $EvidenceDirectory 'android-build'
        & (Join-Path $repo 'tools/build/build_current.ps1') -SdkRoot $SdkRoot -JdkRoot $JdkRoot -Gradle $Gradle -Git $Git -EvidenceDirectory $buildEvidence
        $buildResult = Get-Content -LiteralPath (Join-Path $buildEvidence 'result.json') -Raw | ConvertFrom-Json
        if ($buildResult.exitCode -ne 0 -or $buildResult.sourceCommit -ne $sourceSha -or $buildResult.sourceDirty) {
            throw 'Android result is not an exact clean-source success'
        }
        $artifacts = @($buildResult.artifacts)
        if ($artifacts.Count -ne 1) { throw "Expected exactly one debug APK, found $($artifacts.Count)" }
        $artifact = $artifacts[0]
        if (-not (Test-Path -LiteralPath $artifact.path -PathType Leaf)) { throw 'APK disappeared after build' }
        $hash = (Get-FileHash -LiteralPath $artifact.path -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($hash -ne $artifact.sha256) { throw 'APK digest differs from build evidence' }
        $script:completed.Add('Gradle testDebugUnitTest and assembleDebug')
        Invoke-Checked 'android-jvm-summary' $Python @('tools/ci/report_junit.py', 'app/build/test-results/testDebugUnitTest')
        Invoke-Checked 'intermediate-apk-audit' $Python @('tools/ci/audit_cloud_apk.py', $artifact.path, '--build-tools', (Join-Path $SdkRoot 'build-tools/35.0.1'), '--pre-sign')
        $notRun.Add('Stable preview APK signing / installation (separate trusted local-only process, no keystore committed)')
        Write-Host "UNSIGNED-FOR-UPDATE APK candidate: $($artifact.path)"
        Write-Host "SHA-256: $hash"
    } else {
        $notRun.Add('Gradle Android build, APK audit, signing and device installation (HostOnly)')
    }
    $result = 'passed-with-explicit-unverified-items'
    $failedStep = ''
} catch {
    Write-Error -ErrorAction Continue ("Local verification failed: " + $_.Exception.Message)
    throw
} finally {
    $summary = @{
        result = $result
        sourceCommit = $sourceSha
        started = $started.ToString('o')
        ended = [DateTimeOffset]::Now.ToString('o')
        completedSteps = @($completed.ToArray())
        notRun = @($notRun.ToArray())
        failedStep = $failedStep
        signedPreview = $false
        deviceVerified = $false
        githubHostedMinutesUsed = 0
    }
    $summary | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $EvidenceDirectory 'summary.json') -Encoding utf8
    $env:JAVA_HOME = $oldJava
    $env:ANDROID_HOME = $oldAndroid
    $env:ANDROID_SDK_ROOT = $oldSdkRoot
    $env:PYTHONUTF8 = $oldPythonUtf8
    $env:PATH = $oldPath
    Set-Location $oldLocation
    Write-Host "Local evidence: $EvidenceDirectory"
}
