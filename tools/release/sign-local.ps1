#requires -Version 7.2
param([switch]$Initialize,[string]$Apk,[string]$Output)
$ErrorActionPreference='Stop'
if (!$IsWindows) { throw 'Windows DPAPI required' }
$dir=Join-Path $env:LOCALAPPDATA 'Seesea\Signing'
$key=Join-Path $dir 'release.p12'
$pass=Join-Path $dir 'release.dpapi'
$cert=Join-Path $dir 'release.der'
$bt=Join-Path $env:ANDROID_HOME 'build-tools\35.0.1'
$kt=Join-Path $env:JAVA_HOME 'bin\keytool.exe'
function Assert-Success { if ($LASTEXITCODE -ne 0) { throw "Signing tool failed ($LASTEXITCODE)" } }
try {
    if ($Initialize) {
        if (Test-Path $dir) { throw 'Existing signing directory. Will not overwrite.' }
        New-Item -ItemType Directory -Path $dir | Out-Null
        $sid=[Security.Principal.WindowsIdentity]::GetCurrent().User.Value
        icacls.exe $dir /inheritance:r /grant:r "*$($sid):(OI)(CI)F" | Out-Null
        Assert-Success
        $env:SEESEA_SIGN_ONCE=[Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(48))
        ConvertTo-SecureString $env:SEESEA_SIGN_ONCE -AsPlainText -Force | ConvertFrom-SecureString | Set-Content -LiteralPath $pass
        & $kt -genkeypair -storetype PKCS12 -keystore $key -alias seesea -keyalg RSA -keysize 4096 -validity 15000 -dname 'CN=Seesea Android' -storepass:env SEESEA_SIGN_ONCE
        Assert-Success
        & $kt -exportcert -keystore $key -alias seesea -storepass:env SEESEA_SIGN_ONCE -file $cert
        Assert-Success
        (Get-FileHash $cert).Hash
        return
    }
    if (!$Apk -or !$Output -or (Test-Path $Output)) { throw 'Specify unsigned APK and a new output file' }
    $meta=& "$bt\aapt.exe" dump badging $Apk
    Assert-Success
    if ($meta[0] -notmatch "^package: name='org\.fcitx\.fcitx5\.android' versionCode='1422' versionName='0\.71' " -or $meta -match '^application-debuggable') { throw 'Unexpected package or debug build' }
    $secure=Get-Content -LiteralPath $pass | ConvertTo-SecureString
    $env:SEESEA_SIGN_ONCE=[Net.NetworkCredential]::new('', $secure).Password
    & "$bt\apksigner.bat" sign --ks $key --ks-key-alias seesea --ks-pass env:SEESEA_SIGN_ONCE --out $Output $Apk
    Assert-Success
    $result=& "$bt\apksigner.bat" verify --verbose --print-certs $Output
    Assert-Success
    $expected=(Get-FileHash $cert).Hash
    if (!($result -match "^Signer #1 certificate SHA-256 digest: $expected$")) { throw 'Unexpected signing certificate' }
    & "$bt\zipalign.exe" -c -P 16 4 $Output
    Assert-Success
    Get-FileHash $Output
} finally { Remove-Item Env:SEESEA_SIGN_ONCE -ErrorAction SilentlyContinue }

