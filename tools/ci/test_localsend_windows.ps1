# SPDX-License-Identifier: LGPL-2.1-or-later
# Build the current Windows LocalSend client and run its headless self-check.
# It does not touch the real clipboard or prove cross-device interoperability.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Dotnet,
    [Parameter(Mandatory)][string]$EvidenceDirectory,
    [switch]$NoRestore
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$dotnetPath = (Resolve-Path -LiteralPath $Dotnet).Path
New-Item -ItemType Directory -Path $EvidenceDirectory -Force | Out-Null
$evidence = (Resolve-Path -LiteralPath $EvidenceDirectory).Path
$out = Join-Path $evidence 'desktop-bin'
$obj = (Join-Path $evidence 'desktop-obj') + [IO.Path]::DirectorySeparatorChar
$report = Join-Path $evidence ('desktop-self-check-' + [guid]::NewGuid().ToString('N') + '.txt')
$oldHome = $env:DOTNET_CLI_HOME
$oldTelemetry = $env:DOTNET_CLI_TELEMETRY_OPTOUT
$oldCert = $env:DOTNET_GENERATE_ASPNET_CERTIFICATE
$oldNoLogo = $env:DOTNET_NOLOGO
try {
    $env:DOTNET_CLI_HOME = Join-Path $evidence 'dotnet-home'
    $env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'
    $env:DOTNET_GENERATE_ASPNET_CERTIFICATE = 'false'
    $env:DOTNET_NOLOGO = '1'
    $project = Join-Path $repo 'desktop/clipboard-sync/standalone/PenguinClipboardSync.csproj'
    $buildArgs = @('build', $project, '-c', 'Release', '-o', $out,
        "-p:BaseIntermediateOutputPath=$obj", '-p:NuGetAudit=false', '-warnaserror', '--nologo')
    if ($NoRestore) { $buildArgs += '--no-restore' }
    & $dotnetPath @buildArgs
    if ($LASTEXITCODE -ne 0) { throw "Windows LocalSend build failed (exit $LASTEXITCODE)" }
    $exe = Join-Path $out 'PenguinClipboardSync.exe'
    if (-not (Test-Path -LiteralPath $exe -PathType Leaf)) { throw 'Windows client executable missing' }
    $process = Start-Process -FilePath $exe -ArgumentList @("--self-check=`"$report`"") -WindowStyle Hidden -PassThru
    if (-not $process.WaitForExit(60000)) {
        Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue
        throw 'Windows LocalSend self-check timed out'
    }
    if ($process.ExitCode -ne 0) { throw "Windows self-check failed (exit $($process.ExitCode))" }
    if (-not (Test-Path -LiteralPath $report -PathType Leaf) -or
        -not (Select-String -LiteralPath $report -Pattern '^SELF-CHECK OK$' -Quiet)) {
        throw 'Windows self-check did not produce a successful report'
    }
    Get-Content -LiteralPath $report
    Write-Host 'PASS: current Windows LocalSend headless self-check; not a cross-device test'
} finally {
    $env:DOTNET_CLI_HOME = $oldHome
    $env:DOTNET_CLI_TELEMETRY_OPTOUT = $oldTelemetry
    $env:DOTNET_GENERATE_ASPNET_CERTIFICATE = $oldCert
    $env:DOTNET_NOLOGO = $oldNoLogo
}
