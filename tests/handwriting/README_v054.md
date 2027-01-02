# Handwriting v0.5.4 verification

The bundled PP-OCRv5 model and character file are unchanged. The file has 18,383 distinct labels and already includes Chinese punctuation, book brackets, digits and arithmetic signs. It lacks `‘` and fullwidth `［］｛｝` (ASCII counterparts are present). A label's presence does not prove handwriting accuracy.

Chinese single-glyph decoding now retains actual supported symbol/number CTC outputs. The original Han-only CTC distribution and rejection/second-view policy remain independent, so adding symbol probability mass cannot erase a Han result. Sequence decoding now admits the same Chinese symbol range.

Offline symbol supplementation compares complete pen trajectories with small geometric templates: aspect ratio, stroke count, total path length, 24 equally spaced path samples, RMS/max distance, both drawing directions and stroke permutations. It does not identify symbols solely from the number of dots. Candidates from this path have source `stroke-symbol` and null CTC probability; numeric neural alternatives keep their actual CTC probabilities. A strong Han remains before shape-identical `+` or `-`. Small complete circles offer `0`, `O` and `。`; taps and short strokes remain undecided. Existing candidate clicks are still required to commit text.

## Evidence

- Seven handwriting JVM mains pass, including `SymbolEvidenceTest` (20 checks), `SingleGlyphDecoderTest` (221), `AutomaticInkTest` (28) and `HandwritingDecisionTest` (18).
- `run_typography_host_tests.py` executes the actual shared typography setter with Android boundary doubles: 12 checks at scaled densities 1–2.5. Both candidate paths reference the same 20sp/default font configuration. Both source contract tests pass.
- `handwriting-v052-baseline.json` runs independently compiled exact offline Java files extracted from the restored v0.5.2 source ZIP.
- `handwriting-v054-han.json` uses the same 974 saved external/synthetic traces, real bundled CPU ORT and current production Java normalization/CTC/decision.
- `handwriting-v054-comparison.json` records exact baseline source hashes. All prior confirmed top candidates and rejection decisions are unchanged across 974 traces; 78/78 development Han and 483/512 held-out Han top candidates remain correct. 270/300 held-out noise traces remain rejected. These numbers describe this corpus, not user handwriting.
- `handwriting-v054-symbols.json`: 30 authored symbol development trajectories give 30/30 candidate hits and 21/30 top candidates. These geometric forms also inform the templates; they are regression fixtures, not held-out accuracy evidence. Both tap/short-stroke controls are rejected. `probe_symbols.py` reproduces the probe.

## Remaining validation

Host probes use Pillow as a raster surrogate, not Android Canvas. The Android typography assertion added to `OfflineHandwritingInstrumentedTest` has not been executed. Real MotionEvent capture, natural user writing, Android font rendering, actual panel height, APK installation/upgrade, device latency and input-session transitions still require device execution. No new or larger model was downloaded.
