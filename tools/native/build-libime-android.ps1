param(
    [string]$Ndk = "",
    [string]$EcmPrefix = "",
    [string]$DepsPrefix = "",
    [string]$SrcTarball = "",
    [string]$Out = "$PSScriptRoot\\..\\..\\..\\..\\native-build",
    [switch]$SkipVerify
)

$ErrorActionPreference = "Stop"
$repo = Resolve-Path "$PSScriptRoot\\..\\.."
$patches = Join-Path $PSScriptRoot "patches"

if (-not $Ndk) { throw "缺少 -Ndk（NDK 根目录，需含 build/cmake/android.toolchain.cmake）" }
if (-not $EcmPrefix) { throw "缺少 -EcmPrefix（含 share/ECM/cmake）" }
if (-not $DepsPrefix) { throw "缺少 -DepsPrefix（arm64-v8a 的 fcitx5/Fcitx5Utils/zstd 前缀）" }
if (-not $SrcTarball) { throw "缺少 -SrcTarball（fcitx-libime-1bae691 源码 tar.gz）" }

$llvm = Join-Path $Ndk "toolchains\\llvm\\prebuilt\\windows-x86_64\\bin"
$strip = Join-Path $llvm "llvm-strip.exe"
$nm = Join-Path $llvm "llvm-nm.exe"
$cmake = "cmake"

New-Item -ItemType Directory -Force -Path $Out | Out-Null
$srcRoot = Join-Path $Out "src"
$buildDir = Join-Path $Out "build"
if (Test-Path $srcRoot) { Remove-Item -Recurse -Force $srcRoot }
New-Item -ItemType Directory -Force -Path $srcRoot | Out-Null

Write-Host "解压源码..."
tar -xzf $SrcTarball -C $srcRoot
$tree = Get-ChildItem $srcRoot -Directory | Select-Object -First 1
if (-not (Test-Path (Join-Path $tree.FullName "src\\libime"))) { throw "解压目录结构不符合预期：$($tree.FullName)" }

Write-Host "应用补丁..."
Push-Location $tree.FullName
try {
    foreach ($p in Get-ChildItem $patches -Filter "*.patch" | Sort-Object Name) {
        Write-Host "  -> $($p.Name)"
        bash -c "patch -p1 -s < `"$($p.FullName)`""
        if ($LASTEXITCODE -ne 0) { throw "补丁失败：$($p.Name)" }
    }

    Write-Host "配置..."
    & $cmake -S . -B $buildDir -G Ninja `
        "-DCMAKE_TOOLCHAIN_FILE=$($Ndk.Replace('\\','/'))/build/cmake/android.toolchain.cmake" `
        "-DANDROID_ABI=arm64-v8a" `
        "-DANDROID_PLATFORM=android-23" `
        "-DCMAKE_BUILD_TYPE=RelWithDebInfo" `
        "-DCMAKE_PREFIX_PATH=$DepsPrefix" `
        "-DECM_DIR=$EcmPrefix/share/ECM/cmake" `
        "-DBUILD_SHARED_LIBS=ON" `
        "-DBUILD_SHARED_FCITX_ADDON=ON" `
        "-DENABLE_DATA=OFF" "-DENABLE_DOC=OFF" "-DENABLE_TEST=OFF" "-DENABLE_TOOLS=OFF"
    if ($LASTEXITCODE -ne 0) { throw "cmake 配置失败" }

    Write-Host "构建 libIMEPinyin..."
    & $cmake --build $buildDir --target libIMEPinyin libIMECore
    if ($LASTEXITCODE -ne 0) { throw "构建失败" }
}
finally {
    Pop-Location
}

$core = Join-Path $buildDir "bin\libIMECore.so"
$coreDest = Join-Path $repo "app\src\main\jniLibs\arm64-v8a\libIMECore.so"
& $strip --strip-unneeded $core
if ($LASTEXITCODE) { throw "裁剪 libIMECore.so 失败" }
if (-not $SkipVerify) {
    $coreHash = (Get-Content "$repo/tools/native70/lock.json" -Raw | ConvertFrom-Json).arm64.'libIMECore.so'
    if ((Get-FileHash -LiteralPath $core -Algorithm SHA256).Hash -ne $coreHash) {
        throw "libIMECore.so 与原生库锁不一致。请核查工具链、依赖和 0004 补丁，构建结果保留在 $buildDir"
    }
}
$so = Join-Path $buildDir "bin\\libIMEPinyin.so"
if (-not (Test-Path $so)) { throw "未找到产物：$so" }

& $strip -s $so
$symbolCount = (& $nm -D --defined-only $so | Measure-Object).Count
$nineKey = (& $nm -D --defined-only $so | Select-String "useNineKey" | Measure-Object).Count
Write-Host "导出符号数：$symbolCount（期望 276）"
Write-Host "useNineKey 相关符号：$nineKey（期望 2）"

if (-not $SkipVerify) {
    if ($symbolCount -ne 276) { throw "导出符号数不等于 276，说明补丁未完整应用" }
    if ($nineKey -lt 2) { throw "缺少九键符号，装上会 dlopen 失败" }
    $lookupNBest = & $nm -D --defined-only $so | Select-String "setLookupNBest"
    if (-not $lookupNBest -or -not (& $nm -D --defined-only $so | Select-String "usesExactLookup")) { throw "缺少独立整句查询的 setLookupNBest 符号" }
}

$dest = Join-Path $repo "app\\src\\main\\jniLibs\\arm64-v8a\\libIMEPinyin.so"
Copy-Item $so $dest -Force
Copy-Item -LiteralPath $core -Destination $coreDest -Force
$hash = (Get-FileHash $dest -Algorithm SHA256).Hash.ToLower()
Write-Host "已写入：$dest"
Write-Host "sha256：$hash"
Write-Host "（历史交付件哈希为 ed806297b4cade12f8db147b8d138e39ccf3d609236489c30229128c0b635537；重建环境不同时字节可能不同，但符号数必须一致）"
