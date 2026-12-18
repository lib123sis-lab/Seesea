# Offline portable Vosk/Java endpoint reproduction

`tools/voice/validate_public_audio_endpoint.py` uses only Python's standard library, a local JDK 17, the actual production `VoiceEndpointDetector.java`, an already downloaded official Vosk native Windows DLL, extracted bundled model files, and a pinned official WAV. It performs no network access, package installation, microphone access, uploads, PATH changes, Git operations, or repository writes. Its output is observations rather than a blanket pass/fail claim.

## Usage

Requires 64-bit Windows Python and a JDK containing `bin/java.exe` and `bin/javac.exe`. Provide existing inputs; use an output directory outside the repository and outside the model/DLL directories. The script compiles a snapshot of the supplied repository's current production source into the output directory.

```powershell
python tools/voice/validate_public_audio_endpoint.py `
  --repo '<repository-root>' `
  --fixture '<downloaded-official-test.wav>' `
  --vosk-dll '<extracted-official-wheel>/vosk/libvosk.dll' `
  --models '<extracted-bundled-model-directory>' `
  --java-home '<jdk-17-directory>' `
  --output '<new-validation-output-directory>'
```

`--models` points directly to the directory containing `am/final.mdl`, `conf/`, `graph/`, and `ivector/`, matching the bundled model ZIP's root. Keep the other DLLs from the official wheel alongside `libvosk.dll`. No Python Vosk package import or third-party Python modules are needed: the script calls the official DLL's C API through ctypes and temporarily registers its directory with `os.add_dll_directory`. It does not modify PATH.

Exit 0 means all observations were collected; it does not mean every transcript matches. Exit 1 means invalid input, compilation, native decoding, or another execution step failed. Inspect stderr and `commands.json`. Hashes are verified before compilation/decoding. Output includes an immutable source snapshot, compiled Java classes, raw synthetic-pause PCM variants, exact command results, and `results.json` containing native decoder segment/word events and preservation measurements.

To compare revisions, run separately with each revision's production source and separate output directories. Keep the fixture, DLL, model, and JDK inputs identical. The source SHA-256 is recorded in each result. The supplied script runs the current production source; it does not contain an alternate detector implementation.

## Pinned public inputs and provenance

Official fixture:

- Upstream repository: https://github.com/alphacep/vosk-api
- Commit: `4ab9821510b488efb7740094714a130bd3545e90`
- WAV: https://raw.githubusercontent.com/alphacep/vosk-api/4ab9821510b488efb7740094714a130bd3545e90/python/example/test.wav
- SHA-256: `dcfea5712c43a43ba7ae8083afb39d36993e5a69c46e88b68aaa72b65cb615bb`
- Format: uncompressed signed 16-bit mono PCM, 16000 Hz, 132928 samples (8.308 seconds).
- Repository license: https://github.com/alphacep/vosk-api/blob/4ab9821510b488efb7740094714a130bd3545e90/COPYING (Apache 2.0). No separate recording-specific license or speaker provenance was established at the fixture location. This workflow does not upload or redistribute it.

Official host engine:

- PyPI metadata: https://pypi.org/pypi/vosk/0.3.45/json
- Wheel: https://files.pythonhosted.org/packages/c0/4c/deb0861f7da9696f8a255f1731bb73e9412cca29c4b3888a3fcb2a930a59/vosk-0.3.45-py3-none-win_amd64.whl
- Wheel SHA-256, checked against official PyPI metadata: `6994ddc68556c7e5730c3b6f6bad13320e3519b13ce3ed2aa25a86724e7c10ac`.
- `vosk/libvosk.dll` SHA-256 enforced by script: `9331c2f6a32cf77141af27c9750e79532718f51bbc2e3cea3c60f14ca4251e4e`.
- PyPI metadata identifies Apache Software License; repository COPYING is Apache 2.0.
- Host Vosk 0.3.45 differs from the application's Android Vosk 0.3.47; no device equivalence is claimed.

Model:

- Existing repository asset `app/src/main/assets/voice/model-en.zip`, identified by bundled NOTICE as `vosk-model-small-en-us-0.15`.
- ZIP SHA-256 enforced by script: `60daa70ace0ab01f75176f41ffd1ae51b4ca671ddf03284c6249f9562e599900`.
- Every supplied extracted model file is checked against its original bundled ZIP bytes; no model downloads or modifications occur.
- Official model source/license: https://alphacephei.com/vosk/models (Apache 2.0).
- Preserve the bundled `NOTICE.txt` and `LICENSE-APACHE-2.0.txt` if distributing model assets separately. This script distributes no models.

## What the observations mean

All PCM samples, including individual zeros and completely zero packets, are retained. Native decoder calls and the production endpoint harness use 3200-sample (200 ms) packets. The endpoint-cut stream includes the triggering packet, matching the recorder's queue-before-endpoint ordering. Full transcription concatenates every finalized Vosk result plus FinalResult, rather than reading only the last segment. Discarded tails are independently decoded to expose later words that would be lost.

`all_nonzero_samples_retained` means every discarded sample equals zero; it does not imply transcription accuracy. `transcript_equal` compares two actual decoder transcripts without ground truth. The native decoder can vary text for identical inputs, so preserve mismatches and inspect sample retention and word events rather than declaring all output correct.

The 2.2-second pause inserted at 3 seconds combines with an existing natural pause and can intentionally end the session before later words. It is labelled `long_pause_limitation`; no forced pass, utterance stitching, or hidden sample deletion occurs. The 9-second lead tests the intentional 8-second no-speech boundary. Short clips and their internal pauses exercise different packet boundaries and may behave differently.

These observations cover one public English digit recording and derived pauses. They do not validate Chinese/game vocabulary, ground-truth accuracy, Android microphone/queue/lifecycle behavior, physical devices, general background noise, battery use, or real DeepL requests.
