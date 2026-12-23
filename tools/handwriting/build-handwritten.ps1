# SPDX-License-Identifier: LGPL-2.1-or-later
# Requires the verified ncnn-20261020-android SDK directory. See docs/HANDWRITING-CASIA-RESEARCH.md.
param([Parameter(Mandatory)][string]$Sdk, [string]$EmulatorOutput, [string]$Ndk = "$env:ANDROID_HOME/ndk/28.0.13004108")
$ErrorActionPreference='Stop'
$compiler = Join-Path $Ndk 'toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe'
$targets = @{'arm64-v8a'='aarch64-linux-android23'}
if ($EmulatorOutput) { $targets['x86_64']='x86_64-linux-android23' }
foreach ($abi in $targets.Keys) {
    $out = if ($abi -eq 'x86_64') { $EmulatorOutput } else {
        Join-Path $PSScriptRoot "../../app/src/main/jniLibs/$abi"
    }
    New-Item -ItemType Directory -Force -Path $out | Out-Null
    & $compiler "--target=$($targets[$abi])" -std=c++17 -O3 -shared -fPIC -fvisibility=hidden -static-libstdc++ "$PSScriptRoot/ncnn/simpleomp.cpp" `
        "-I$Sdk/$abi/include/ncnn" "$PSScriptRoot/handwritten_jni.cpp" "$Sdk/$abi/lib/libncnn.a" `
        '-Wl,--exclude-libs,ALL,--gc-sections,-z,max-page-size=16384,-z,defs,-soname,libseesea_ink.so' `
        -landroid -ljnigraphics -llog -s -o "$out/libseesea_ink.so"
    if ($LASTEXITCODE) { throw "NCNN JNI build failed for $abi" }
}
