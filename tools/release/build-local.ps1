#Requires -Version 7.2
# Run from an Android checkout on Windows. Only remove byte-verified build copies.
[CmdletBinding()]
param([switch] $KeepCopies, [switch] $Offline, [switch] $CleanVerifiedCopiesOnly)
$ErrorActionPreference = 'Stop'
$root = (Get-Item -LiteralPath "$PSScriptRoot\..\..").FullName
function Assert-LocalDirectory([string] $path) {
    $current = Get-Item -LiteralPath $path -Force
    if (!$current.PSIsContainer -or $current.FullName -ne $path) { throw 'Unexpected directory' }
    while ($null -ne $current) {
        if ($current.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Linked path $path" }
        $current = $current.Parent
    }
}
Assert-LocalDirectory $root
if (!(Test-Path -LiteralPath "$root\app\src\main\AndroidManifest.xml")) { throw 'Missing Android source tree' }
if (!$CleanVerifiedCopiesOnly) {
    Push-Location -LiteralPath $root
    try {
        $flags = @('--no-daemon','--max-workers=2','--no-build-cache',':app:assembleRelease')
        if ($Offline) { $flags += '--offline' }
        & .\gradlew.bat @flags
        if ($LASTEXITCODE) { throw "Release build failed ($LASTEXITCODE)" }
    } finally { Pop-Location }
}
if ($KeepCopies) { return }
if (Get-Process java,javaw,studio64 -ErrorAction SilentlyContinue) {
    Write-Warning 'A JVM or Android Studio is active. Skipping cleanup.'
    return
}
$base = "$root\app\build\intermediates"
if (!(Test-Path -LiteralPath $base)) { return }
Assert-LocalDirectory $base
$removed = 0L
$count = 0
foreach ($variant in 'debug','release') {
    $task = if ($variant -eq 'debug') { 'Debug' } else { 'Release' }
    $assets = "$base\assets\$variant\merge$($task)Assets"
    if (!(Test-Path -LiteralPath $assets)) { continue }
    Assert-LocalDirectory $assets
    $items = Get-ChildItem -LiteralPath $assets -Recurse -Force
    if ($items.Where({ $_.Attributes -band [IO.FileAttributes]::ReparsePoint },'First')) {
        throw 'Linked build output'
    }
    foreach ($item in $items.Where({ !$_.PSIsContainer -and $_.Length -ge 1MB })) {
        if (!$item.FullName.StartsWith("$assets\") -or $item.LinkType) { continue }
        $rel = $item.FullName.Substring($assets.Length + 1)
        if ($rel -notmatch '^(fonts|handwriting|ranking|translation|usr|voice\\bilingual|lexicon)\\' -or
            $rel -match 'qwen|llama|千问|通义') { continue }
        $original = "$root\app\src\main\assets\$rel"
        if ($rel.StartsWith('voice\bilingual\')) { $original = "$root\app\build\generated\bundledVoice\assets\$rel" }
        if (!(Test-Path -LiteralPath $original -PathType Leaf)) { continue }
        Assert-LocalDirectory (Split-Path -LiteralPath $original)
        $src = Get-Item -LiteralPath $original
        if ($src.LinkType -or $src.Length -ne $item.Length) { continue }
        $hash = (Get-FileHash -LiteralPath $src.FullName).Hash
        if ($hash -ne (Get-FileHash -LiteralPath $item.FullName).Hash) { continue }
        $jar = "$base\compressed_assets\$variant\compress$($task)Assets\out\assets\$rel.jar"
        if (Test-Path -LiteralPath $jar -PathType Leaf) {
            Assert-LocalDirectory (Split-Path -LiteralPath $jar)
            $packed = Get-Item -LiteralPath $jar
            if ($packed.LinkType -or $packed.FullName -ne $jar) { continue }
            $zip = [IO.Compression.ZipFile]::OpenRead($jar)
            try {
                if ($zip.Entries.Count -ne 1 -or $zip.Entries[0].FullName -cne ('assets/' + $rel.Replace('\','/'))) { continue }
                $stream = $zip.Entries[0].Open()
                try { $same = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($stream)) -eq $hash }
                finally { $stream.Dispose() }
            } finally { $zip.Dispose() }
            if (!$same) { continue }
            Remove-Item -LiteralPath $packed.FullName -ErrorAction Stop
            $removed += $packed.Length
            $count++
        }
        Remove-Item -LiteralPath $item.FullName -ErrorAction Stop
        $removed += $item.Length
        $count++
    }
}
Write-Output "Removed $count verified build copies ($removed bytes)"
