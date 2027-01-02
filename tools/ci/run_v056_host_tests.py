#!/usr/bin/env python3
"""Production Java host checks for restored v0.5.6 modules.

These tests compile against the actual shipped sources; no Android runtime is claimed.
"""
from pathlib import Path
import subprocess
import tempfile
ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/org/fcitx/fcitx5/android'
MODEL=ROOT/'app/src/main/assets/handwriting/handwriting-zh_CN.model'
TRANSLATION=ROOT/'app/src/main/assets/translation'
TESTS=ROOT/'tests'
EXPERIMENTAL=ROOT/'tools/translation/experimental/java'
files=[
 *[EXPERIMENTAL/f'{name}.java' for name in ('ChineseWordBoundaries','SentencePieceNormalizer','MultilingualTokenizer')],
 TESTS/'translation/ChineseWordBoundariesTest.java',
 TESTS/'translation/MultilingualTokenizerHostTest.java',
 SRC/'input/voice/VoiceAutoStart.java',
 SRC/'input/voice/VoiceEndpointDetector.java',
 TESTS/'voice/VoiceEndpointDetectorTest.java',
 SRC/'input/voice/VoiceInsertGuard.java',
 TESTS/'voice/VoiceInsertGuardTest.java',
 SRC/'input/voice/VoicePinyinCandidates.java',
 TESTS/'voice/VoicePinyinCandidatesTest.java',
 TESTS/'voice/VoiceAutoStartTest.java',
 SRC/'input/translation/MarianTokenizer.java',
 SRC/'input/translation/DeepLKeyPolicy.java',
 SRC/'input/translation/DeepLClient.java',
 TESTS/'translation/DeepLClientHostTest.java',
 SRC/'input/translation/TranslationSourceDraft.java',
 SRC/'input/translation/TranslationEventGate.java',
 SRC/'data/resources/FilePackManager.java',
 SRC/'data/pinyin/GamePackStore.java',
 SRC/'data/pinyin/UnifiedGamePackManager.java',
 SRC/'data/pinyin/InstalledVocabulary.java',
 SRC/'data/pinyin/DictionaryBulkOperations.java',
 SRC/'data/pinyin/PublicDictionaryFiles.java',
 TESTS/'dictionaries/UnifiedGamePackHostTest.java',
 TESTS/'dictionaries/UnifiedGamePackUpgradeHostTest.java',
 TESTS/'dictionaries/InstalledVocabularyHostTest.java',
 TESTS/'dictionaries/DictionaryBulkHostTest.java',
 TESTS/'translation/DirectChineseDeepLHostTest.java',
 TESTS/'lexicon/GamePackTransactionTest.java',
 TESTS/'lexicon/DictionaryInterruptedInstallTest.java',
 TESTS/'lexicon/DictionaryConcurrentStoreTest.java',
 TESTS/'lexicon/DictionaryQuarantineTest.java',
 TESTS/'lexicon/DictionaryDurabilityTest.java',
 TESTS/'lexicon/DownloadedDictionaryStoreTest.java',
 TESTS/'translation/packs/DictionaryDownloadTest.java',
 SRC/'input/toolbar/ToolbarPresentation.java',
 SRC/'data/keyboard/ToolbarLayout.java',
 SRC/'data/theme/GlassPolicy.java',
 SRC/'data/theme/NightModePolicy.java',
 TESTS/'theme/NightModePolicyTest.java',
 SRC/'ui/main/SettingsAppearance.java',
 *[SRC/'input/handwriting/offline'/f'{name}.java' for name in ('ZinniaModel','InkGeometry','InkEvidence','InkLayout','SymbolEvidence','RecognitionAlphabet','HandwritingDecision','SingleGlyphDecoder','SequenceDecoder','StrokeCandidates')],
 *[TESTS/'translation'/f'{name}.java' for name in ('MarianTokenizerHostTest','MarianTokenizerCorpusHostTest','TranslationSourceDraftHostTest','TranslationEventGateHostTest')],
 TESTS/'translation/packs/FilePackManagerTest.java',
 TESTS/'translation/packs/FilePackLeaseTest.java',
 TESTS/'toolbar/ToolbarPresentationTest.java',
 TESTS/'theme/GlassPolicyTest.java',
 TESTS/'settings/SettingsAppearanceTest.java',
 TESTS/'handwriting/ZinniaModelTest.java',
]
with tempfile.TemporaryDirectory(prefix='fcitx-v056-host-') as out:
 subprocess.run(['javac','-encoding','UTF-8','-d',out,*map(str,files)],cwd=ROOT,check=True)
 for klass,args in [
  ('ChineseWordBoundariesTest',[ROOT/'data/translation/chinese-boundaries/chinese-boundaries.bin']),
  ('MultilingualTokenizerHostTest',[ROOT/'data/translation/small100-direct',TESTS/'translation/multilingual-tokenizer-goldens.tsv']),
  ('VoiceAutoStartTest',[]),
  ('VoiceEndpointDetectorTest',[]),
  ('VoiceInsertGuardTest',[]),
  ('VoicePinyinCandidatesTest',[]),
  ('DeepLClientHostTest',[]),
  ('DirectChineseDeepLHostTest',[]),
  ('UnifiedGamePackHostTest',[ROOT/'data/lexicon/games/distribution/legacy-v1',ROOT/'work']),
  ('UnifiedGamePackUpgradeHostTest',[ROOT/'data/lexicon/games/distribution/legacy-v1',ROOT/'data/lexicon/games/distribution/roco-world.dict',ROOT/'data/lexicon/games/distribution/unified-games-v3.zip',ROOT/'data/lexicon/games/distribution/pns.dict']),
  ('InstalledVocabularyHostTest',[]),
  ('DictionaryBulkHostTest',[]),
  ('MarianTokenizerHostTest',[TRANSLATION]),
  ('MarianTokenizerCorpusHostTest',[TRANSLATION,TESTS/'translation/tokenizer-goldens.tsv']),
  ('TranslationSourceDraftHostTest',[]),
  ('TranslationEventGateHostTest',[]),
  ('FilePackManagerTest',[]),
  ('FilePackLeaseTest',[]),
  ('DictionaryDownloadTest',[]),
  ('GamePackTransactionTest',[]),
  ('DictionaryInterruptedInstallTest',[]),
  ('DictionaryConcurrentStoreTest',[]),
  ('DictionaryQuarantineTest',[]),
  ('DictionaryDurabilityTest',[]),
  ('DownloadedDictionaryStoreTest',[]),
  ('ToolbarPresentationTest',[]),
  ('GlassPolicyTest',[]),
  ('NightModePolicyTest',[]),
  ('SettingsAppearanceTest',[]),
  ('org.fcitx.fcitx5.android.input.handwriting.offline.ZinniaModelTest',[MODEL]),
 ]:
  subprocess.run(['java','-cp',out,klass,*map(str,args)],cwd=ROOT,check=True)
print('PASS: retained pure-Java source regressions')
