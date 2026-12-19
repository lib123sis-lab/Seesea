#requires -Version 7.2
param([Parameter(Mandatory)][string]$Apk,[switch]$Preview,[switch]$Publish,[string[]]$BaseApk=@(),[string[]]$Route=@())
$ErrorActionPreference='Stop'
$repo='lib123sis-lab/Seesea'
$bt=Join-Path $env:ANDROID_HOME 'build-tools/35.0.1'
$apkPath=(Resolve-Path -LiteralPath $Apk).Path
$meta=& "$bt/aapt.exe" dump badging $apkPath
if ($LASTEXITCODE -or $meta -match '^application-debuggable' -or
    $meta[0] -notmatch "^package: name='(?:seesea\.ime|org\.fcitx\.fcitx5\.android)' versionCode='(\d+)' versionName='([0-9.]+)'") {throw 'Expected a Seesea release APK'}
$version=$Matches[2]
$code=$Matches[1]
$bridge=$version -eq '0.71' -and $code -eq '1422'
$initial=$version -eq '0.72' -and $code -eq '1432'
if ($bridge -ne $meta[0].StartsWith("package: name='org.fcitx.fcitx5.android' ") -or
    (($bridge -or $initial) -and $Preview)){throw 'Migration package or channel mismatch'}
$tag=if($bridge -or $initial){"v$version"}else{"v$version-$code"}
# Keep /latest on the migration release while 0.70 clients rely on it.
$latest=if($bridge){'--latest'}else{'--latest=false'}
$name="Seesea-$version-arm64-v8a.apk"
if ([IO.Path]::GetFileName($apkPath) -cne $name) {throw "Use $name"}
$cert=& "$bt/apksigner.bat" verify --print-certs $apkPath
if ($LASTEXITCODE -or !($cert -match '^Signer #1 certificate SHA-256 digest: fa7523ce6804df3d308df77a675a01281d4bebb948000d2bfb84ae4d1c04f643$')) {throw 'Unexpected signer'}
$archive=[IO.Compression.ZipFile]::OpenRead($apkPath)
try {
    $entry=$archive.GetEntry('assets/release-notes.txt')
    if (!$entry -or $entry.Length -gt 4096){throw 'Missing or oversized release notes'}
    $reader=[IO.StreamReader]::new($entry.Open())
    try {$notes=$reader.ReadToEnd().Trim()} finally {$reader.Dispose()}
} finally {$archive.Dispose()}
$lines=$notes -split '\r?\n',2
if ($lines[0] -cne "### $version 更新（$code）" -or $lines.Count -lt 2 -or $lines[1].Trim().Length -notin (8..600)) {throw 'Missing or mismatched summary'}
$hash=(Get-FileHash -LiteralPath $apkPath).Hash.ToLowerInvariant()
$anchor=if($bridge){'migration'}else{'download'}
$body="**[官网加速下载](https://lib123sis-lab.github.io/Seesea/#$anchor) · [迁移说明](https://lib123sis-lab.github.io/Seesea/#migration)**`n`n$notes`n`n### 安装`n`n$name`n`nAPK SHA-256`n`n$hash"
$notesPath=[IO.Path]::ChangeExtension($apkPath,'md')
[IO.File]::WriteAllText($notesPath,$body)
$extra=@()
if($Publish -or $BaseApk.Count -gt 0){
    $folder=Join-Path ([IO.Path]::GetDirectoryName($apkPath)) "plans-$hash"
    $routes=@()
    foreach($r in $Route){$routes+='--route';$routes+=$r}
    $made=python "$PSScriptRoot/update_plan.py" $apkPath $folder @BaseApk @routes
    if($LASTEXITCODE -or $made -ne $hash){throw 'Could not generate update plan'}
    & "$PSScriptRoot/sign-plan.ps1" -Plan "$folder/$hash.json"
    $extra+=("$folder/$hash.plan")
    $info=Get-Content "$folder/$hash.json" -Raw | ConvertFrom-Json
    foreach ($delta in $info.deltas){$extra+="$folder/Seesea-$($delta.base)-$($delta.sha).delta"}
}
if (!$Publish){Write-Output "Prepared $tag. No upload.";return}
$existing=gh api "repos/$repo/releases?per_page=100" |ConvertFrom-Json
if($LASTEXITCODE){throw 'Release lookup failed'}
$found=$existing|Where-Object tag_name -eq $tag
if($found){
    $asset=@($found.assets|Where-Object name -eq $name)
    if($Preview -or !$found.prerelease -or $found.draft -or $asset.Count -ne 1 -or $asset[0].digest -ne "sha256:$hash"){throw 'Refusing to replace a build'}
    gh release edit $tag --repo $repo --prerelease=false $latest --notes-file $notesPath --title "Seesea $version ($code)"
} else {
    $channel=if($Preview){'--prerelease'}else{$latest}
    gh release create $tag $apkPath @extra --repo $repo --verify-tag --title "Seesea $version ($code)" --notes-file $notesPath $channel
}
if($LASTEXITCODE){throw 'Publication failed'}
