$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

# 自签名代码签名证书（当前用户存储，10 年有效）。没有商用代码签名证书时，
# 这是让 Windows 能看到「发布者 + 数字签名」且不被 SmartScreen 直接判定为「无签名」的唯一办法。
$subject = 'CN=忧郁的企鹅之声, O=企鹅互联, C=CN'
$cert = Get-ChildItem Cert:\CurrentUser\My | Where-Object { $_.Subject -eq $subject -and $_.HasPrivateKey } | Select-Object -First 1
if (-not $cert) {
    $cert = New-SelfSignedCertificate -Type CodeSigningCert -Subject $subject `
        -CertStoreLocation Cert:\CurrentUser\My -NotAfter (Get-Date).AddYears(10) `
        -KeyUsage DigitalSignature -KeySpec Signature `
        -TextExtension @('2.5.29.37={text}1.3.6.1.5.5.7.3.3')
    Write-Output "created certificate $($cert.Thumbprint)"
} else {
    Write-Output "reusing certificate $($cert.Thumbprint)"
}

# 把公钥证书导出一份，用户可在「受信任的根证书颁发机构」里导入以消除「未知发布者」。
$cerPath = Join-Path $root 'dist\忧郁的企鹅之声-代码签名证书.cer'
New-Item -ItemType Directory -Force -Path (Split-Path $cerPath) | Out-Null
Export-Certificate -Cert $cert -FilePath $cerPath -Force | Out-Null

function Sign-Exe([string]$path) {
    if (-not (Test-Path $path)) { throw "missing $path" }
    $sig = Set-AuthenticodeSignature -FilePath $path -Certificate $cert `
        -TimestampServer 'http://timestamp.digicert.com' -HashAlgorithm SHA256
    $status = (Get-AuthenticodeSignature -FilePath $path).Status
    Write-Output ("{0} => {1}" -f (Split-Path $path -Leaf), $status)
}

Sign-Exe (Join-Path $root 'out\app\PenguinClipboardSync.exe')
Sign-Exe (Join-Path $root 'out\setup\忧郁的企鹅之声-安装程序.exe')

Get-ChildItem Cert:\CurrentUser\My | Where-Object { $_.Subject -eq $subject } |
    Select-Object Thumbprint, Subject, NotAfter | Format-List
