# Android Hy-MT2 JNI

This CPU-only library accepts one previously verified local file, Seesea B derived from Tencent
[Hy-MT2-1.8B-1.25Bit](https://huggingface.co/tencent/Hy-MT2-1.8B-1.25Bit-GGUF/tree/main),
upstream SHA-256 cc497fe8f033b52b3b8b00a7669e9661435432f9d4cd43f7ed24400c01507a93.
Only the tied token embedding changes from Q6_K to Q4_K. The deployed file has 398068896 bytes,
SHA-256 27b50a028f454891d3a38368bd8e3517f2c5d17c8196c881361f40dc095b7601.
See [reproduction](lab/README.md) and [evaluation](lab/RESULTS.md).
It is **not a general GGUF reader**. Keep model hash verification in the
caller. The model stores STQ1_0 as type 42. Our pinned llama.cpp
[PR 22836](https://github.com/ggml-org/llama.cpp/pull/22836) snapshot
[1e411d8](https://github.com/ggml-org/llama.cpp/tree/1e411d8f5a1e23525fa3265dfb4bd76265465397)
reserves 42 for Q2_0 and uses 43 for STQ1_0. CMake adapts only the reader
in the build directory. Verified B weights and a clean source checkout
are required. llama.cpp and json.hpp MIT notices are bundled under
app/src/main/assets/licenses/llama-*.txt.

## Rebuild

Run with PowerShell 7, Git, Android SDK CMake 3.31.6 and NDK 28.0.13004108.
Use a new writable work directory outside the repo. Run from the repo root.

~~~powershell
$work = Join-Path $env:TEMP "seesea-hy-$([guid]::NewGuid())"
./tools/hy-native/Build.ps1 -Work $work -Sdk $env:ANDROID_HOME
Get-FileHash app/src/main/jniLibs/arm64-v8a/libseesea_hy.so
~~~

The script replaces only libseesea_hy.so in the ARM64 ABI directory.
API 23, 16 KiB ELF alignment, baseline arm64, static libc++, no GPU driver,
networking or OpenMP dependency. Rebuilds should use the exact toolchain
above and fresh Git sources. Keep the library in Git LFS.

## Standalone Android smoke check

The x86_64 CLI links the same model loader and generation loop without
JNI. Use an isolated emulator with enough free space. These examples
exercise six language pairs in both directions and do not test the keyboard,
JNI or ARM implementation. smoke-outputs.txt records one run on API 35.
Inspect translations for meaning, script and omissions. Do not count a
nonempty result as an accuracy score.

~~~powershell
./tools/hy-native/Build.ps1 -Work $work -Sdk $env:ANDROID_HOME -Check
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
$device = "emulator-5554"
& $adb -s $device push "$work/x86_64/probe" /data/local/tmp/hy-test
& $adb -s $device push tools/hy-native/smoke-prompts.txt /data/local/tmp/hy-cases
& $adb -s $device push app/src/main/assets/translation/Hy-MT2-1.8B-1.25Bit.gguf /data/local/tmp/hy-probe.gguf
& $adb -s $device shell "cd /data/local/tmp && chmod 700 hy-test && ./hy-test hy-probe.gguf < hy-cases"
& $adb -s $device shell "cd /data/local/tmp && rm -f hy-test hy-probe.gguf hy-cases"
~~~

Input lines are complete prompts, including BOS and role tokens. The
generation loop caps the prompt at 1024 tokens and the response at 512.
It raises an error rather than returning a partial answer when a limit is
exceeded. Call cancel from another thread to interrupt and release when
the service is idle. HyNative serializes access to the cached model.

## APK-backed inference (0.69.1)

HyService verifies the packaged GGUF digest once per service process and
opens the uncompressed asset with openFd. JNI duplicates the descriptor
and seeks to the asset offset. The CMake adaptations keep GGUF padding
relative to the asset and tensor offsets relative to the APK. For a
4-byte aligned asset, round the mapped CPU buffer start down to the
32-byte boundary without moving the tensor data. Keep mapping lazy to
avoid prefetching unrelated APK contents. Test on a build whose asset
offset is not a multiple of 32 as well as on an aligned build.

Only successful translation from the packaged model retires the old
hash-named private GGUF and staging file. Test upgrades with existing
data using HyTranslationTest. The standalone probe above uses
a raw GGUF and cannot exercise an APK offset.
