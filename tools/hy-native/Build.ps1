param([Parameter(Mandatory)] [string]$Work, [string]$Sdk=$env:ANDROID_HOME, [switch]$Check, [switch]$VoiceEdit)
$ErrorActionPreference = 'Stop'
$commit='1e411d8f5a1e23525fa3265dfb4bd76265465397'
$src="$Work/src"
$bin="$Sdk/cmake/3.31.6/bin"
$ndk="$Sdk/ndk/28.0.13004108"
function Assert-Success { if ($LASTEXITCODE) {throw "command failed ($LASTEXITCODE)"} }
if (!(Test-Path "$src/.git")) {
    git init -c core.longpaths=true -q $src
    Assert-Success
    git -C $src fetch --depth=1 https://github.com/ggml-org/llama.cpp.git $commit
    Assert-Success
    git -C $src checkout -q --detach FETCH_HEAD
    Assert-Success
}
if ((git -C $src rev-parse HEAD) -ne $commit -or (git -C $src status --porcelain)) {throw 'Unexpected llama.cpp checkout'}
$abis=if ($Check) { @('x86_64') } else { @('arm64-v8a') }
foreach($abi in $abis) {
    $out=if ($VoiceEdit) { "$Work/edit-$abi" } else { "$Work/$abi" }
    $bytes=if ($VoiceEdit) { 396704800 } else { 0 }
    $lib=if ($VoiceEdit) { 'libseesea_edit.so' } else { 'libseesea_hy.so' }
    & "$bin/cmake.exe" -S $PSScriptRoot -B $out -G Ninja "-DCMAKE_MAKE_PROGRAM=$bin/ninja.exe" "-DLLAMA_SRC=$src" "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" "-DANDROID_ABI=$abi" -DANDROID_PLATFORM=android-23 -DCMAKE_BUILD_TYPE=Release -DANDROID_STL=c++_static "-DVOICE_EDIT_BYTES=$bytes"
    Assert-Success
    $target=if($Check){'probe'}else{'seesea_hy'}
    & "$bin/cmake.exe" --build $out -j 7 --target $target
    Assert-Success
    if (!$Check) {
        Copy-Item -LiteralPath "$out/$lib" -Destination "$PSScriptRoot/../../app/src/main/jniLibs/$abi/$lib" -Force
    }
}
