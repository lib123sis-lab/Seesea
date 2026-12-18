#!/usr/bin/env python3
"""Platform-neutral exact tokenizer/trie tests; no weights or remote inference."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
EXPERIMENT = ROOT / 'tools/translation/experimental/java'
TESTS = ROOT / 'tests/translation'
with tempfile.TemporaryDirectory(prefix='penguin-direct-host-') as output:
    sources = [EXPERIMENT / f'{name}.java' for name in
               ('ChineseWordBoundaries', 'SentencePieceNormalizer', 'MultilingualTokenizer')]
    sources += [ROOT / 'app/src/main/java/org/fcitx/fcitx5/android/input/translation/MarianTokenizer.java']
    sources += [TESTS / f'{name}.java' for name in
                ('ChineseWordBoundariesTest', 'MultilingualTokenizerHostTest')]
    subprocess.run(['javac', '-encoding', 'UTF-8', '-d', output, *map(str, sources)], check=True)
    for klass, args in [
        ('ChineseWordBoundariesTest', [ROOT / 'data/translation/chinese-boundaries/chinese-boundaries.bin']),
        ('MultilingualTokenizerHostTest', [ROOT / 'data/translation/small100-direct', TESTS / 'multilingual-tokenizer-goldens.tsv']),
    ]:
        subprocess.run(['java', '-Xmx128m', '-cp', output, klass, *map(str, args)], check=True)
print('PASS: exact BPE and Chinese boundaries; no model-quality or Android claim')
