#!/usr/bin/env python3
"""Run production pure-Java host logic regressions without Android/Gradle."""
from pathlib import Path
import subprocess
import tempfile

ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/org/fcitx/fcitx5/android'
SOURCES=[p for p in (SRC/'input/handwriting/offline').glob('*.java') if p.name not in {'NeuralModel.java', 'HandwrittenModel.java', 'InkConsensus.java', 'InkRasterizer.java'}]
SOURCES+=list((SRC/'input/calculator').glob('*.java'))
SOURCES+=[SRC/'data/lexicon/LexiconMigrationPlan.java',SRC/'input/keyboard/SlideHoldGate.java',SRC/'input/keyboard/KeyboardHitTest.java',SRC/'input/adaptive/KeyboardViewportSizing.java',SRC/'data/backup/BackupRestoreJournal.java',SRC/'data/backup/BackupRestoreRecoveryPolicy.java',SRC/'data/backup/BackupRestoreIntegrityScanner.java',SRC/'data/backup/BackupRestoreSnapshotCapture.java',SRC/'data/backup/BackupRestoreRollback.java',SRC/'data/backup/BackupRestoreApply.java',SRC/'data/backup/NativeRestorePause.java',SRC/'data/backup/BackupRestoreStartupGate.java',SRC/'data/backup/BackupRestoreStartupRecovery.java',SRC/'data/theme/PenguinPolicy.java']
SOURCES+=[SRC/'data/keyboard/ToolbarLayout.java',SRC/'input/toolbar/ToolbarPresentation.java',
          SRC/'input/bar/ComposingCandidatePolicy.java']
TESTS=list((ROOT/'tests/calculator').glob('*Test.java'))+list((ROOT/'tests/handwriting').glob('*Test.java'))
TESTS+=[ROOT/'tests/backup/BackupHostLinks.java',ROOT/'tools/lexicon/tests/LexiconMigrationTest.java',ROOT/'tests/gesture/SlideHoldGateTest.java',ROOT/'tests/keyboard/KeyboardHitTestTest.java',ROOT/'tests/keyboard/KeyboardViewportSizingTest.java',ROOT/'tests/backup/BackupRestoreJournalTest.java',ROOT/'tests/backup/BackupRestoreRecoveryPolicyTest.java',ROOT/'tests/backup/BackupRestoreIntegrityScannerTest.java',ROOT/'tests/backup/BackupRestoreSnapshotCaptureTest.java',ROOT/'tests/backup/BackupRestoreRollbackTest.java',ROOT/'tests/backup/BackupRestoreApplyTest.java',ROOT/'tests/backup/NativeRestorePauseTest.java',ROOT/'tests/backup/BackupRestoreStartupGateTest.java',ROOT/'tests/backup/BackupRestoreStartupRecoveryTest.java',ROOT/'tests/theme/PenguinPolicyTest.java']
TESTS+=[ROOT/'tests/toolbar/ToolbarPresentationTest.java',ROOT/'tests/toolbar/ToolbarOrderTest.java',
        ROOT/'tests/toolbar/ComposingCandidatePolicyTest.java']
SOURCES += [SRC/'data/pinyin/DictionaryImportStaging.java']
TESTS += [ROOT/'tests/backup/DictionaryImportStagingTest.java']
SOURCES += [SRC/'data/backup/PersonalRestoreWriteGate.java']
TESTS += [ROOT/'tests/backup/PersonalRestoreWriteGateTest.java']
SOURCES += [SRC/'data/backup/PersonalFileRestore.java']
TESTS += [ROOT/'tests/backup/PersonalFileRestoreTest.java']
SOURCES += [SRC/'data/backup/NativeBackupFingerprint.java']
TESTS += [ROOT/'tests/backup/NativeBackupFingerprintTest.java']
CLASSES=['SingleGlyphDecoderTest','RecognitionWorkerTest','InkGeometryTest','AutomaticInkTest','HandwritingDraftTest',
         'LexiconMigrationTest','SlideHoldGateTest','KeyboardHitTestTest','KeyboardViewportSizingTest','BackupRestoreJournalTest','BackupRestoreRecoveryPolicyTest','BackupRestoreIntegrityScannerTest','BackupRestoreSnapshotCaptureTest','BackupRestoreRollbackTest','BackupRestoreApplyTest','NativeRestorePauseTest','BackupRestoreStartupGateTest','BackupRestoreStartupRecoveryTest','HandwritingDecisionTest','SymbolEvidenceTest',
         'CalculatorTest','LiveCalculatorTest','PenguinPolicyTest','ToolbarPresentationTest','ToolbarOrderTest','ComposingCandidatePolicyTest']
CLASSES += ['DictionaryImportStagingTest']
CLASSES += ['PersonalRestoreWriteGateTest']
CLASSES += ['PersonalFileRestoreTest']
CLASSES += ['NativeBackupFingerprintTest']
SOURCES += [SRC/'data/clipboard/sync/ImagePayload.java', SRC/'data/clipboard/PinnedImageAssets.java']
TESTS += [ROOT/'tests/backup/PinnedImageAssetsTest.java']
CLASSES += ['PinnedImageAssetsTest']
TESTS += [ROOT/'tests/clipboard-sync/ImagePayloadCurrentTest.java']
CLASSES += ['ImagePayloadCurrentTest']
CLASSES += ['RecognitionReleaseFailureTest','RecognitionResourceStateTest','BundledModelVerifierTest']
SOURCES += [SRC/'data/theme/CharacterScenePolicy.java']
TESTS += [ROOT/'tests/theme/CharacterScenePolicyTest.java']
CLASSES += ['CharacterScenePolicyTest']
with tempfile.TemporaryDirectory(prefix='fcitx-host-tests-') as out:
    subprocess.run(['javac','-encoding','UTF-8','-cp',str(ROOT/'app/libs/onnxruntime-android-classes.jar'),'-d',out,*map(str,SOURCES+TESTS)],cwd=ROOT,check=True)
    for main in CLASSES:
        subprocess.run(['java','-cp',out,main],cwd=ROOT,check=True)
print(f'PASS: {len(CLASSES)} production Java host test mains')
