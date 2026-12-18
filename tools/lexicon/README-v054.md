# Supplemental dictionaries and conservative voice vocabulary

Dependencies: Python 3.12+, `pypinyin==0.55.0`,
`opencc-python-reimplemented==0.1.7`; native `libime_pinyindict` matching the
bundled dictionaries. JVM tests also need the project's Kotlin/Gradle jars and
JDK. Tests are transcripts and confidence fixtures, **not recordings or ASR WER**.

```sh
python -m pip install --target /tmp/fcitx-lexicon-python pypinyin==0.55.0 opencc-python-reimplemented==0.1.7
export PYTHONPATH=/tmp/fcitx-lexicon-python
python tools/lexicon/collect_musicbrainz.py --output data/music/v054/expanded --pages 3 --target 10000 --max-seconds 900
```

The target counts unique eligible Chinese spellings, not recording MBIDs.
Collection is resumable, serial, limited to one request per second or slower,
with 12-second request timeout and a total wall-clock bound. Successful pages
save factual core metadata and derived TSV/native text/voice candidates.
The seed list favours established Chinese classic, folk and independent artists;
it is not a chart. English titles stay in source metadata; no Chinese translation
or invented transliteration is inserted. Only Chinese titles/artists/attested
album titles/aliases become dictionary words. Traditional forms are normalized
once and equal (word, pinyin) pairs deduplicate. Licensing is in
[data/music/v054/README.md](../../data/music/v054/README.md).

Stop collectors before finalization. First decode unchanged base packs into
`/tmp/fcitx-sc-v054.txt` and `/tmp/fcitx-modern-v054.txt` using the same native
converter; these base entries are excluded from the new personal native pack.
Daily words remain in their independent daily pack. Native base dictionaries,
language models and learned user history are never rewritten.

```sh
python tools/lexicon/finalize_v054.py --converter /path/to/libime_pinyindict --library-dir /path/to/libime-libraries
python -m unittest discover -s tools/lexicon/tests
source /tmp/fcitx-build-tools/env.sh
python tests/voice/run_poetry_tests.py
python tests/voice/run_host_tests.py
python tests/voice/run_startup_descriptor_tests.py
```

Finalization merges sources by MBID, emits neutral additive weights `0`, compiles
both supplemental native packs, decodes them back, and verifies exact
word/pinyin/weight multiplicity. Counts in `data/music/v054/manifest.json` distinguish
source MBIDs, unique music words, added personal/daily words, and native pairs
remaining after baseline exclusion. The excluded word/pinyin TSV is an audit of
existing base coverage, not new words added merely to inflate a total.

Voice candidates reuse the real pronunciation map and the original whole-phrase
postprocessor. The Chinese Vosk recognizer remains open dictation, with no grammar
restriction. Candidate selection uses a compact 64-bit deletion signature;
matching candidates must also pass exact character-context comparison to defeat
hash collisions. Vocabulary requires 4–24 Chinese characters, exactly one
same-pronunciation substitution, actual changed-word confidence <=0.45, three
unchanged characters with confidence >=0.8, and a unique candidate. Whole-phrase
low confidence, missing evidence, extra prose, multiple substitutions and 2–3
character names/titles are protected. Poetry retains its previous 10–80 character
policy. Punctuation and raw-text recovery, microphone handling and session guards
are preserved. These gates are conservative policy; no audio calibration or ASR
accuracy improvement has been measured.
