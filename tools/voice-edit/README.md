# On-device dictation and ink

The signed APK limit is 1,600,000,000 bytes. Run verify_apk.py with the signed reference and candidate. Recognition hashes must match apart from the pinned shared decoder, which also requires tools/bench/verify_asr_embedding.py and Android speech regression. Keep the recognition source and reference recordings separate from editing. The optional graph is for evaluation until the independent accuracy, memory and latency checks pass.

## Dictation

The candidate uses a local Chinese editor and a decision guard. Do not bundle a separate GGUF, edit JNI library or a return translation. The historical teacher used for offline calibration is [liangyue36/qwen3-0.6b-dictation-polish-GGUF](https://huggingface.co/liangyue36/qwen3-0.6b-dictation-polish-GGUF/tree/1adad3606e0f447ed0fd4a1c665353edca34c372), v8b Q8_0, Apache-2.0. Input SHA-256 f02d9c62d249bad358d491ec0864509c7dfe5b370c216f18951282e80a3dfc43. 

### Text model validation

Run from the repository root with Python 3. The generated context selector is
a small fixed point classifier for local span edits. Its training examples
are hand-authored contexts. An in-sample fit is a reproducibility check only.

    python -B tools/voice-edit/train_register.py --check
    python -B tools/voice-edit/train_register.py --cross-validate
    python -B tools/voice-edit/context_trial.py
    python -B -m unittest discover -s tools/voice-edit

The second command removes each right phrase and all its associated left
contexts from the action before refitting. The third groups the same right
phrase across actions in five folds to compare local and shared features.
These diagnostic fits neither generate release weights nor measure audio CER.

Run `python -B tools/voice-edit/corpus_audit.py TRAIN.jsonl EVAL.jsonl` before
using a reviewed corpus. The schema and category keys are in corpus_audit.py.
Use stable pseudonymous speaker and recording IDs, and label related paraphrases
with one family ID before splitting. Include actual source, permitted scope,
teacher version and cleaning revision. The tool compares normalized inputs,
number-independent skeletons and group IDs using an ephemeral SQLite index.
It reports missing coverage and exits nonzero on violations. The checks do
not independently verify licenses, reviewer identities or semantic similarity.
A human must assess provenance, near duplicates and any fact or tone changes.

## Handwriting

[Youmo 2026-12-14](https://github.com/Sraw/youmo-ime/releases/tag/handwriting-models-20261214) archive SHA-256 7fe76857fd34514d292e61c5a149d2367d927760aa24d8434a2d0a22089adb3e. The bundled manifest records training provenance and the individual hashes. Dual-model agreement can reorder an existing candidate. Joined traces may get one additional tap choice from a pen-lift retry. Two separated clusters can supply a pair only if the original recognizers returned no choices. Preserve multi-character input, manual selection and rejected traces. Run the signed app on Android before accepting new model formats. Compare final ordering with and without the corroborated glyph on identical input. Track both gains and losses, rejected traces and timing.


## Correction decision calibration

Run `python <repo>/tools/voice-edit/distill.py --generate --export` from the calibration directory containing `polish-q8.gguf`, `system.txt` and the matching llama.cpp CLI under `runtime/`. Requires Python requests. The teacher is local and receives synthetic text only. Audit the generated labels in run8/ before accepting a change. The 208 template examples and 96 short-name examples are calibration data, not an accuracy test. The four families use independent acceptance estimates. Negative contexts are vetoed first even if the teacher would rewrite them. The narrow decision gates do not constitute generative model retraining. Dates must pass separate structural checks. 
## Editor interaction and tests

Unchanged and punctuation-only results bypass the chooser. Original and revision are reversible previews. Tapping a preview or typing commits once. Explicit spoken punctuation bypasses rewriting. Check focus, connection, generation and composing ownership on interruption. Test standard and handwriting surfaces. Measure capture, recognition, local editing, preview readiness and commit separately. Full microphone testing and blind comparisons must be recorded independently of synthetic component timings.

## Pause and repetition scorer

The optional post-recognition edits use a quantized context classifier. See
[CS2W](https://github.com/guozishan/CS2W/tree/be6e0519b433cfa9d8388b23308f1380716254fd)
and the attribution in app/src/main/assets/licenses/CS2W.txt. Use the exact
training split and Python 3. No network or recordings are used by training.

    python -B tools/voice-edit/train_fluency.py path/to/CS2W/data/train.jsonl --check

The first fit uses lexical features. The second keeps those quantized scores
fixed and learns a correction to the log odds from word classes and their
immediate left and right contexts. The classes are hand-authored and exported
with the weights. Only repeated words below the lexical threshold can use this
additional evidence. Grammatical boundaries, emphasis and negation still need
separate checks in FluencyEditor. Keep all evaluation splits out of both fits.

Omit `--check` to regenerate FluencyWeights.kt. The source file digest is checked
after newline normalization. These research weights are distinct from any
future training on the larger human-reviewed Seesea corpus. Assess val and
test separately, keep the raw transcripts out of the distribution, and
verify the behavior of the packaged editor, including quote/negation guards.

### Recheck overlap and edit distance

Use JDK 17 and Python 3.10+ with two trusted JVM classpaths. Put the chosen
compiled SpeechEditor and its dependencies (including Kotlin stdlib) first on
each classpath. Run from the repository root.

    python -B tools/voice-edit/evaluate_fluency.py path/to/CS2W/data --baseline OLD_CLASSPATH --candidate NEW_CLASSPATH

The Java bridge calls draft and needsChoice. When no choice would be offered,
the metric uses the original text. Otherwise it evaluates the alternative,
without assuming a user selected it. The report contains counts only.
After normalized exact deduplication against train, val and earlier test rows,
each stricter slice excludes short inputs without trigrams and filters by
maximum character-trigram Jaccard similarity to any earlier input. It does
not measure speaker overlap, meaning, acceptability or ASR performance.
The long count uses 40 normalized characters. Literal edit distances include
punctuation, and the same row can appear in several nested slices.
