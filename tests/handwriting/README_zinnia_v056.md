# v0.5.6 offline ordered-stroke model

The APK includes the genuine pretrained Tegaki Simplified Chinese 0.3 Zinnia
model: 6,763 labels, 26,834,816 bytes. Model SHA-256:
`e16153d1ff267cd479aea260d6f71a3edda8b4ba06db2d121513adda65a4449e`.
The LGPL-2.1 model and BSD-3-Clause engine notices are bundled in the APK.
No character template or project test-label model substitutes for these weights.

Source: https://deb.debian.org/debian/pool/main/t/tegaki-zinnia-simplified-chinese/tegaki-zinnia-simplified-chinese_0.3.orig.tar.gz
Archive SHA-256: `63f29e7d7c7a71e94ab003353924304ab2a870a8e220a77800cf984c0620d41f`.
Feature/model Java port follows `feature.cpp`, `feature.h`, `recognizer.cpp`:
https://github.com/taku910/zinnia/tree/581faa8f6f15e4a7b21964be3a5ec36265c80e5b/zinnia

Only an eligible compact Chinese glyph lazily loads the optional model. English,
text lines, symbols and suspect ink do not load it. A load failure logs a warning
and keeps raster recognition available. The serial recognition worker closes the
model after its existing idle interval; close drops the stroke model reference.
Load time, inference and candidate merge time use distinct diagnostic stages.

The existing raster top candidate stays first. Trained stroke alternatives appear
before the long raster tail. Raster-rejected ink stays rejected; stroke alternatives
can only appear in the explicit 核对候选 path. The source is `tegaki-zinnia`,
ranking score is a raw SVM margin, and CTC probability is null. SVM margins are not
probabilities and never authorize automatic acceptance or automatic text insertion.
Multi-character raster routing, English and symbol recognition remain in place.

Native/Java parity was rerun after environment recovery: 972 pinned normalized
traces, all top-five label lists identical, maximum score difference 0.000005603
(native input coordinates rounded to a millionth). See native-stroke-parity.json.

The 590 Tegaki reference samples reuse the pretrained model training source.
Raw top-one compatibility is 586/590, NOT independent accuracy. Conservative
stroke alternatives include correct labels for prior wrong raster-top examples
塥, 暧, 鳆, 铡, 茭, 沩, 匦, 弪, 鲧, 纩, 赓, 揎, 镳, 颟. No claim is made
that this improves natural handwriting precision for a new writer. Joined
cursive strokes are a known weakness: none of the 64 synthetic joined Han traces
was correctly recognized by the stroke model.

A margin gate (score >= .9, gap >= 1, compact, non-suspect, total path/strokes
<= 1.2) admitted three of 500 newly seeded random multistroke negatives, including
干 at margin 2.87. Hence the production route preserves automatic rejection.
Negative rows have no correct character label: reference-label top-one is null,
not a misleading noise-rejection statistic.

Run `python tests/handwriting/run_zinnia_host_tests.py --java-home /path/to/jdk
--output /path/to/stroke-model.json`. The runner tests real model parsing,
recognition, label coverage, raster-top preservation and probability semantics,
and regenerates the 500 negative gestures from seed 991027.

The larger writing action opens a bounded IME dialog and does not change the
normal keyboard height. It is not the Android system fullscreen handwriting API.
Pen priority and cancellation follow Android's tool-type and API-33
FLAG_CANCELED mechanism; hardware palm classification/hover support and real
stylus latency require device validation. Instrumentation tests cover injected
pen/palm pointer sequences, normal finger input and canceled input. Their
execution status must be reported separately from compilation.

Opt-in local diagnostics now retain native event timestamps and separate load,
preprocess, inference, decode, actual pause before submission, candidate frame
readiness, and submission-to-frame times. Ranking scores and CTC probabilities
remain separate. Existing offline replay fixtures without timestamps remain
explicitly untimed.
