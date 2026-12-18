#requires -Version 5.1
<#
Import the verified Fcitx5 Android v0.5.6 source into the EXISTING private GitHub repo.
Requirements: Git for Windows (including Git Credential Manager), GitHub write access.
Put this script and both build-kit parts in one Windows folder, then run:
powershell -ExecutionPolicy Bypass -File .\IMPORT_V056.ps1
No signing private keys are needed or uploaded.
#>
param(
    [string]$PartsDirectory = $PSScriptRoot,
    [string]$Repository = 'https://github.com/lib123sis-lab/fcitx5-android-private.git'
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$ExpectedSha256 = 'b8dbe0c8d794208ea73630922be396a4b468052a928ebd8ff040e58cd389e6bc'
$ArchivePath = Join-Path $PartsDirectory 'fcitx5-v0.5.6-windows-build-kit.zip'
$PartNames = @('fcitx5-v056-build-kit.part01', 'fcitx5-v056-build-kit.part02')
$RequiredSourceFiles = @('gradlew', 'settings.gradle.kts', 'app/build.gradle.kts', '.github/workflows/fcitx5-build.yml', 'tools/ci/verify_source.py')
$Scratch = Join-Path ([System.IO.Path]::GetTempPath()) ('fcitx5-v056-import-' + [guid]::NewGuid().ToString('N'))

if (-not (Get-Command git -ErrorAction SilentlyContinue)) {
    throw 'Git for Windows is required. Install it from https://git-scm.com/download/win and retry.'
}
if (-not (Test-Path -LiteralPath $ArchivePath -PathType Leaf)) {
    foreach ($PartName in $PartNames) {
        if (-not (Test-Path -LiteralPath (Join-Path $PartsDirectory $PartName) -PathType Leaf)) {
            throw "Missing archive part: $PartName"
        }
    }
    Write-Host 'Joining the two source archive parts...'
    $Output = [System.IO.File]::Open($ArchivePath, [System.IO.FileMode]::Create, [System.IO.FileAccess]::Write)
    try {
        foreach ($PartName in $PartNames) {
            $InputFile = [System.IO.File]::OpenRead((Join-Path $PartsDirectory $PartName))
            try { $InputFile.CopyTo($Output) } finally { $InputFile.Dispose() }
        }
        $Output.Flush()
    } finally { $Output.Dispose() }
}

$ActualSha256 = (Get-FileHash -LiteralPath $ArchivePath -Algorithm SHA256).Hash.ToLowerInvariant()
if ($ActualSha256 -ne $ExpectedSha256) {
    throw "Archive checksum mismatch: $ActualSha256. Nothing will be uploaded."
}
Write-Host 'Source archive SHA-256 verified.'

New-Item -ItemType Directory -Path $Scratch -Force | Out-Null
$Succeeded = $false
try {
    $ExtractDir = Join-Path $Scratch 'unpacked'
    Expand-Archive -LiteralPath $ArchivePath -DestinationPath $ExtractDir -Force
    $SourceDir = Join-Path $ExtractDir 'fcitx5-v0.5.6'
    foreach ($RelativePath in $RequiredSourceFiles) {
        if (-not (Test-Path -LiteralPath (Join-Path $SourceDir $RelativePath) -PathType Leaf)) {
            throw "Missing expected source file: $RelativePath"
        }
    }
    $SourceFiles = @(Get-ChildItem -LiteralPath $SourceDir -Recurse -File -Force)
    if ($SourceFiles.Count -lt 1400) {
        throw "Too few source files ($($SourceFiles.Count)); refusing incomplete migration."
    }
    foreach ($Item in $SourceFiles) {
        if ($Item.Name -match '(?i)\.(jks|keystore|p12|pfx|env)$' -or $Item.Name -ieq 'local.properties') {
            throw "Potential secret/configuration file found: $($Item.FullName). Nothing will be uploaded."
        }
        if ($Item.Length -ge 100MB) {
            throw "GitHub 100 MB file limit exceeded: $($Item.FullName)"
        }
    }

    $RepoDir = Join-Path $Scratch 'github-repo'
    Write-Host 'Cloning your EXISTING private repository. Git may ask you to sign in.'
    & git clone -- $Repository $RepoDir
    if ($LASTEXITCODE -ne 0) { throw 'Git clone failed; check GitHub access and Git Credential Manager.' }

    Write-Host 'Copying source, models, dictionaries, and CI configuration...'
    & robocopy $SourceDir $RepoDir /E /R:2 /W:2 /XD '.git' '.gradle' '.idea' '.cxx' /XF '*.jks' '*.keystore' '*.p12' '*.pfx' '*.env' 'local.properties' /NFL /NDL /NJH /NJS
    if ($LASTEXITCODE -gt 7) { throw "File copy failed (robocopy exit code $LASTEXITCODE)." }

    & git -C $RepoDir add --all
    if ($LASTEXITCODE -ne 0) { throw 'git add failed.' }
    # Keep historical source and patch files byte-for-byte, including pre-existing whitespace.
    # The initial import must not modify upstream files just to pass a style check.
    $StagedPaths = @(& git -C $RepoDir diff --cached --name-only)
    if ($StagedPaths.Count -lt 1400) {
        throw "Too few files staged ($($StagedPaths.Count)); refusing incomplete migration."
    }

    $GitName = & git -C $RepoDir config user.name
    if (-not $GitName) { & git -C $RepoDir config user.name 'Fcitx5 Source Migration' }
    $GitEmail = & git -C $RepoDir config user.email
    if (-not $GitEmail) { & git -C $RepoDir config user.email 'fcitx5-migration@users.noreply.github.com' }

    Write-Host "Committing $($StagedPaths.Count) files..."
    & git -C $RepoDir commit -m 'Import Fcitx5 Android v0.5.6 complete source and offline assets'
    if ($LASTEXITCODE -ne 0) { throw 'Git commit failed.' }
    Write-Host 'Pushing to main. Large model assets may take time...'
    & git -C $RepoDir push origin HEAD:main
    if ($LASTEXITCODE -ne 0) { throw 'Git push failed. No success is claimed.' }
    $Commit = & git -C $RepoDir rev-parse HEAD
    Write-Host "SUCCESS: import pushed. Commit: $Commit"
    Write-Host 'Next step: run the fcitx5-build GitHub Actions workflow and review its build logs.'
    $Succeeded = $true
}
finally {
    if ($Succeeded) {
        Remove-Item -LiteralPath $Scratch -Recurse -Force -ErrorAction SilentlyContinue
    } else {
        Write-Warning "Import did not finish. Temporary working files were retained at: $Scratch"
    }
}
