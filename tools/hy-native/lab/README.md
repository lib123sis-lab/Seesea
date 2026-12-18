# Hy-MT2 embedding experiment

These tools run only against the pinned original asset in a disposable x86_64 Android emulator. No microphone, clipboard, network API or actual typing data are needed. The shipped asset is now B. Obtain the upstream Q6_K asset separately as A before running the experiment. The APK slice reader and verifier require B.

## Method

Use the pinned llama.cpp checkout from the parent README. Configure the x86_64 Android build with NDK 28.0.13004108, API 28, CMake 3.31.6, Release, static C++ runtime and the options in the parent CMakeLists. Build targets probe and hy_rows. The test uses a standalone file, greedy decoding, 3 CPU threads, a 1536-token context, and clears the context between cases. Both tools are excluded from normal builds.

Compile Prompts.kt with the app's HyPrompt.kt and ClassicalReading.kt using Kotlin/JVM. Run org.fcitx.fcitx5.android.data.translation.PromptsKt with cases.txt on stdin. Save UTF-8 without BOM and with LF line endings as in. Each line uses ASCII 31 to encode line breaks. Cases have source index (or voice), target index, style index and input text. Style 0 explicitly selects natural. Production UI, postprocessing, retries, caching, recognition and playback are outside this test.

## Reproduction

1. In a fresh emulator working directory put the original asset as A, the binaries as probe and rows, and the prompts as in. Verify the original SHA-256 in the parent README. Work only in a new directory. The raw offset and length below apply to this exact asset.
2. Run the following on the emulator.

~~~sh
chmod 700 probe rows
dd if=A of=raw bs=32 skip=159325 count=6342945
./rows 4 <raw >b
./rows 3 <raw >c
~~~

3. Place A in a new host folder and pull b and c there. For a B-only build, skip the rows 3 command and omit c. Run Python tools/hy-native/variants.py with the folder as its sole argument. It validates the source hash and preserves non-embedding tensors byte for byte. B uses Q4_K, D uses Q3_K, C uses Q3_K with conservative script pruning. C retains shared scripts, byte fallback, special tokens and BPE dependencies. C does not enforce an eight-language whitelist. Copy B.gguf, C.gguf and D.gguf to the emulator as B, C and D.
4. Run the following on the emulator and pull each TSV into the host folder.

~~~sh
for id in A B C D; do
    ./probe "$id" --bench <in >"$id.tsv" 2>"$id.err" || exit 1
done
~~~

5. Run Python tools/hy-native/lab/compare.py with the host folder as its sole argument. Inspect comparison.csv. Each timing covers one full request and the first request includes loading. Do not equate text agreement with accuracy. Inspect semantic drift, dropped numbers, negation and names manually. Retain the comparison, then remove only the experimental working files.

This is a small paired screen. It does not certify the full language inventory, real device latency, power use, model redistribution or an installable replacement.
