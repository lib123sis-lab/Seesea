# On-device dictation and ink

The single release APK must be strictly smaller than 2,147,483,648 bytes after signing. Preserve the Qwen3-ASR tokenizer, frontend, encoder, decoder and runtime byte-for-byte when changing the editor. The translator is independent.

## Dictation

Source [liangyue36/qwen3-0.6b-dictation-polish-GGUF](https://huggingface.co/liangyue36/qwen3-0.6b-dictation-polish-GGUF/tree/1adad3606e0f447ed0fd4a1c665353edca34c372), v8b Q8_0, Apache-2.0. Input SHA-256 f02d9c62d249bad358d491ec0864509c7dfe5b370c216f18951282e80a3dfc43. Use a temporary directory with the source model named polish-q8.gguf and a copy of app/src/main/assets/voice/edit/system.txt. With llama.cpp b9500 on CPU, run these steps from that directory.

```powershell
python <repo>/tools/voice-edit/calibrate.py
llama-imatrix -m polish-q8.gguf -f cal.txt -c 160 -t 4 -tb 4 -ngl 0 --process-output --no-ppl -o ourimat.gguf
llama-quantize --allow-requantize --imatrix ourimat.gguf polish-q8.gguf voice-clean.gguf Q4_K_M 4
```

The packaged GGUF has 396704800 bytes, SHA-256 110eadf7ff1c75c25c010e9401ebf0865d6867c584146d5899a575a3f813e2ec. CPU implementations can round differently. Use the pinned LFS object for exact reconstruction. Build the separate library with tools/hy-native/Build.ps1 -Work <temporary-directory> -VoiceEdit. The byte length in Build.ps1, SpeechEditor.kt and the actual uncompressed asset must agree. Rebuild the auxiliary intent classifier with Python 3 and train_guard.py. Its training phrases are synthetic. The small guard is fitted locally and the teacher calibrates constrained edit families. The 0.6B model is recalibrated and requantized from upstream weights.

Process only the current Chinese segment. Exclude spoken punctuation commands. Do not pass earlier conversation, clipboard, editor selection or hotword lists to the model. The GGUF reviewer can only confirm an extractive correction. SpokenChinese also prepares a local written alternative for conversational requests, reports, transitions and explicit restarts. Compare protected facts before exposing a style change. Present both versions and wait for a choice whenever words differ. The original commit machinery owns the result and must reject stale sessions.

## Handwriting

[Youmo 2026-12-14](https://github.com/Sraw/youmo-ime/releases/tag/handwriting-models-20261214) archive SHA-256 7fe76857fd34514d292e61c5a149d2367d927760aa24d8434a2d0a22089adb3e. The bundled manifest records training provenance and the individual hashes. Dual-model agreement can reorder an existing candidate. Joined traces may get one additional tap choice from a pen-lift retry. Two separated clusters can supply a pair only if the original recognizers returned no choices. Preserve multi-character input, manual selection and rejected traces. Run the signed app on Android before accepting new model formats. Compare final ordering with and without the corroborated glyph on identical input. Track both gains and losses, rejected traces and timing.


## Correction decision calibration

Run `python <repo>/tools/voice-edit/distill.py --generate --export` from the calibration directory containing `polish-q8.gguf`, `system.txt` and the matching llama.cpp CLI under `runtime/`. Requires Python requests. The teacher is local and receives synthetic text only. Audit the generated labels in run8/ before accepting a change. The 208 template examples and 96 short-name examples are calibration data, not an accuracy test. The four families use independent acceptance estimates. Negative contexts are vetoed first even if the teacher would rewrite them. The narrow decision gates do not constitute generative model retraining. Dates must pass separate structural checks. During input the parser can prepare on a background thread, and the optional generative check has a 120 ms delivery target. Report direct inference latency separately from delivery latency.

## Editor interaction and tests

Keep the ASR transcript and its punctuated original until the user chooses. Insert unchanged or punctuation-only results immediately. When an edit changes the words, show both texts in the existing voice window. Keep Original and Rewrite available immediately. Only after the comparison opens, send the revised Chinese tail through the existing on-device Chinese → English → Chinese translator. Do not include the untouched prefix. Keep the third row and button stable even for identical translations. Disable the button only while pending, flag possible meaning changes without hiding the text, and offer an explicit retry on failure. Close the request on dismissal or selection. Verify the immediate two choices, delayed third choice, duplicate and failure paths separately. All choices insert once. Check editor session, connection, generation and live span before committing. Never replace a user edit with a late inference result. Explicit spoken punctuation bypasses rewriting.

Run SpeechEditRegressionTest and the Voice tests. Exercise unchanged output, original and revision selection, leaving the editor, and both standard and handwriting voice surfaces. Distinguish component tests with fixed transcripts from full microphone tests. Report fast-path latency, the review callback and direct GGUF latency separately. The shortened production prompt in app/src/main/assets/voice/edit/system.txt is independent of the calibration prompt.
