param(
 [Parameter(Mandatory)][string]$Dotnet,
 [Parameter(Mandatory)][string]$OutputDirectory,
 [Parameter(Mandatory)][string]$EvidenceDirectory,
 [Parameter(Mandatory)][string]$ToolCache
)
$ErrorActionPreference='Stop'
$repo=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
Set-Location -LiteralPath $repo
$source=(git rev-parse HEAD).Trim()
if($LASTEXITCODE -ne 0 -or @(git status --porcelain).Count -ne 0){throw 'Require clean committed source'}
$output=[IO.Path]::GetFullPath($OutputDirectory)
$evidence=[IO.Path]::GetFullPath($EvidenceDirectory)
foreach($path in @($output,$evidence)){
 if($path.StartsWith($repo.TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase) -or $path -eq $repo){throw 'Build outputs must stay outside source checkout'}
 if(Test-Path -LiteralPath $path){throw 'Refusing to overwrite an existing build checkpoint'}
 New-Item -ItemType Directory -Path $path|Out-Null
}
$dotnetPath=(Resolve-Path -LiteralPath $Dotnet).Path
$env:DOTNET_CLI_TELEMETRY_OPTOUT='1'
$env:DOTNET_SKIP_FIRST_TIME_EXPERIENCE='1'
$env:DOTNET_GENERATE_ASPNET_CERTIFICATE='false'
$cache=[IO.Path]::GetFullPath($ToolCache)
$env:DOTNET_CLI_HOME=Join-Path $cache 'cli-home'
$env:NUGET_PACKAGES=Join-Path $cache 'nuget'
$sdk=(& $dotnetPath --version).Trim()
if($LASTEXITCODE -ne 0 -or $sdk -ne '8.0.426'){throw 'Use the recorded official SDK 8.0.426'}
$bc=Join-Path $repo 'desktop/clipboard-sync/vendor/bouncycastle/BouncyCastle.Cryptography.dll'
if((Get-FileHash -LiteralPath $bc -Algorithm SHA256).Hash -ne 'E5EEAF6D263C493619982FD3638E6135077311D08C961E1FE128F9107D29EBC6'){throw 'Bouncy Castle integrity mismatch'}
$project=Join-Path $repo 'desktop/clipboard-sync/standalone/PenguinClipboardSync.csproj'
$expectedVersion=([xml](Get-Content -LiteralPath $project -Raw)).Project.PropertyGroup.FileVersion
$buildArguments=@('publish',$project,'-c','Release','-r','win-x64','--self-contained','true','-p:RestoreLockedMode=true','-p:RuntimeFrameworkVersion=8.0.32','-p:ContinuousIntegrationBuild=true',"-p:SourceRevisionId=$source",'-o',$output)
$started=[DateTimeOffset]::Now
& $dotnetPath @buildArguments *> (Join-Path $evidence 'publish.log')
$buildExit=$LASTEXITCODE
$dirty=@(git status --porcelain)
if($dirty.Count -ne 0 -or (git rev-parse HEAD).Trim() -ne $source){$buildExit=1}
$record=@{sourceCommit=$source;sourceChangedDuringBuild=($dirty.Count -ne 0);sdk=$sdk;runtime='8.0.32';arguments=$buildArguments;exitCode=$buildExit;started=$started.ToString('o');ended=[DateTimeOffset]::Now.ToString('o')}
if($buildExit -eq 0){
 $files=@(Get-ChildItem -LiteralPath $output -File)
 if($files.Count -ne 1 -or $files[0].Name -ne 'PenguinClipboardSync.exe'){throw 'Expected exactly one standalone EXE'}
 $exe=$files[0];$stream=[IO.File]::OpenRead($exe.FullName)
 try{
  $reader=[IO.BinaryReader]::new($stream)
  if($reader.ReadUInt16() -ne 0x5A4D){throw 'Missing MZ header'}
  $stream.Position=0x3C;$pe=$reader.ReadUInt32();$stream.Position=$pe
  if($reader.ReadUInt32() -ne 0x4550 -or $reader.ReadUInt16() -ne 0x8664){throw 'Expected AMD64 PE executable'}
 }finally{$stream.Dispose()}
 $version=[Diagnostics.FileVersionInfo]::GetVersionInfo($exe.FullName)
 if($version.FileVersion -ne $expectedVersion -or -not $version.ProductVersion.Contains($source)){throw 'EXE version/source metadata mismatch'}
 $runtimeConfig=Get-Content -LiteralPath (Join-Path (Split-Path $project) 'bin/Release/net8.0-windows/win-x64/PenguinClipboardSync.runtimeconfig.json') -Raw|ConvertFrom-Json
 $frameworks=@($runtimeConfig.runtimeOptions.includedFrameworks)
 if($frameworks.Count -ne 2 -or @($frameworks|Where-Object version -ne '8.0.32').Count -ne 0){throw 'Self-contained runtime metadata mismatch'}
 $record.exe=@{path=$exe.FullName;bytes=$exe.Length;sha256=(Get-FileHash -LiteralPath $exe.FullName -Algorithm SHA256).Hash.ToLowerInvariant();architecture='win-x64';fileVersion=$version.FileVersion;productVersion=$version.ProductVersion;singleFile=$true;selfContained=$true;authenticode=(Get-AuthenticodeSignature -LiteralPath $exe.FullName).Status.ToString()}
}
$record|ConvertTo-Json -Depth 7|Set-Content -LiteralPath (Join-Path $evidence 'result.json') -Encoding utf8
Get-Content -LiteralPath (Join-Path $evidence 'publish.log') -Tail 12
if($buildExit -ne 0){exit $buildExit}
$record.exe|ConvertTo-Json
