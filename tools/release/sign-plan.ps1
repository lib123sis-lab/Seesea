#requires -Version 7.2
param([Parameter(Mandatory)][string]$Plan,[switch]$Announcement)
$ErrorActionPreference='Stop'
$folder=Join-Path $env:LOCALAPPDATA 'Seesea\Signing'
$path=(Resolve-Path -LiteralPath $Plan).Path
$data=[IO.File]::ReadAllBytes($path)
$json=[Text.Encoding]::UTF8.GetString($data)|ConvertFrom-Json
if ($Announcement) {
    $release=$json.release
    if ([IO.Path]::GetFileName($path) -cne 'latest.json' -or $release.draft -ne $false -or
        $release.prerelease -ne $false -or $release.assets.Count -ne 1 -or
        $release.tag_name -cnotmatch '^v[0-9.]+(-[0-9]+)?$' -or
        $release.assets[0].digest -cnotmatch '^sha256:[0-9a-f]{64}$' -or
        $release.assets[0].browser_download_url -cne "https://github.com/lib123sis-lab/Seesea/releases/download/$($release.tag_name)/$($release.assets[0].name)") {
        throw 'Unexpected release announcement'
    }
    $prefix="Seesea-release-v1`n"
    $limit=16384
} else {
    if($json.target -cnotmatch '^[a-f0-9]{64}$' -or $json.target -ne [IO.Path]::GetFileNameWithoutExtension($path)){throw 'Unexpected digest'}
    $prefix="Seesea-update-v1`n"
    $limit=262144
}
$secure=Get-Content -LiteralPath "$folder/release.dpapi"|ConvertTo-SecureString
$cert=[Security.Cryptography.X509Certificates.X509Certificate2]::new("$folder/release.p12",$secure,[Security.Cryptography.X509Certificates.X509KeyStorageFlags]::EphemeralKeySet)
try {
    if ($cert.GetCertHashString('SHA256') -ne 'fa7523ce6804df3d308df77a675a01281d4bebb948000d2bfb84ae4d1c04f643'){throw 'Unexpected signing certificate'}
    $key=[Security.Cryptography.X509Certificates.RSACertificateExtensions]::GetRSAPrivateKey($cert)
    $payload=[byte[]]([Text.Encoding]::UTF8.GetBytes($prefix)+$data)
    $sig=$key.SignData($payload,[Security.Cryptography.HashAlgorithmName]::SHA256,[Security.Cryptography.RSASignaturePadding]::Pkcs1)
    $header=[Convert]::ToBase64String($cert.RawData)+"`n"+[Convert]::ToBase64String($sig)+"`n"
    $envelope=[byte[]]([Text.Encoding]::UTF8.GetBytes($header)+$data)
    if($envelope.Length -gt $limit){throw "Signed metadata exceeds $limit bytes"}
    if(!$key.VerifyData($payload,$sig,[Security.Cryptography.HashAlgorithmName]::SHA256,[Security.Cryptography.RSASignaturePadding]::Pkcs1)){throw 'Invalid update signature'}
    [IO.File]::WriteAllBytes([IO.Path]::ChangeExtension($path,'plan'),$envelope)
} finally {
    if($key){$key.Dispose()}
    $cert.Dispose()
    $secure.Dispose()
}
