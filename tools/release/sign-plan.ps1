#requires -Version 7.2
param([Parameter(Mandatory)][string]$Plan)
$ErrorActionPreference='Stop'
$folder=Join-Path $env:LOCALAPPDATA 'Seesea\Signing'
$path=(Resolve-Path -LiteralPath $Plan).Path
$data=[IO.File]::ReadAllBytes($path)
$json=[Text.Encoding]::UTF8.GetString($data)|ConvertFrom-Json
if($json.target -cnotmatch '^[a-f0-9]{64}$' -or $json.target -ne [IO.Path]::GetFileNameWithoutExtension($path)){throw 'Unexpected digest'}
$secure=Get-Content -LiteralPath "$folder/release.dpapi"|ConvertTo-SecureString
$cert=[Security.Cryptography.X509Certificates.X509Certificate2]::new("$folder/release.p12",$secure,[Security.Cryptography.X509Certificates.X509KeyStorageFlags]::EphemeralKeySet)
try {
    if ($cert.GetCertHashString('SHA256') -ne 'fa7523ce6804df3d308df77a675a01281d4bebb948000d2bfb84ae4d1c04f643'){throw 'Unexpected signing certificate'}
    $key=[Security.Cryptography.X509Certificates.RSACertificateExtensions]::GetRSAPrivateKey($cert)
    $payload=[byte[]]([Text.Encoding]::UTF8.GetBytes("Seesea-update-v1`n")+$data)
    $sig=$key.SignData($payload,[Security.Cryptography.HashAlgorithmName]::SHA256,[Security.Cryptography.RSASignaturePadding]::Pkcs1)
    $header=[Convert]::ToBase64String($cert.RawData)+"`n"+[Convert]::ToBase64String($sig)+"`n"
    [IO.File]::WriteAllBytes([IO.Path]::ChangeExtension($path,'plan'),[byte[]]([Text.Encoding]::UTF8.GetBytes($header)+$data))
} finally {
    if($key){$key.Dispose()}
    $cert.Dispose()
    $secure.Dispose()
}
