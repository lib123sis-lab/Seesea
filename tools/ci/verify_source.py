#!/usr/bin/env python3
"""Verify that a fresh git checkout preserves essential precompiled artifacts.

Can run without Gradle/SDK or any network access; it is not an APK test.
"""
from pathlib import Path
import re
import sys
import hashlib
import json

ROOT=Path(__file__).resolve().parents[2]
ASSETS=ROOT/'app/src/main/assets'
REQUIRED=[
    ASSETS/'usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict',
    ASSETS/'usr/share/libime/zh_CN.lm',
    ASSETS/'voice/model-cn.zip',
    ASSETS/'voice/model-en.zip',
    ASSETS/'handwriting/rec.onnx',
    ROOT/'app/libs/onnxruntime-android-classes.jar',
    ROOT/'gradle/wrapper/gradle-wrapper.jar',
    ROOT/'app/src/main/assets/voice/vocabulary-v054.json',
]
for p in REQUIRED:
    assert p.is_file() and p.stat().st_size > 0, f'Missing runtime asset {p}'
libs=list((ROOT/'app/src/main/jniLibs/arm64-v8a').glob('*.so'))
assert len(libs)>=20, f'Incomplete native ARM64 library set: {len(libs)}'
versions=(ROOT/'build-logic/convention/src/main/kotlin/Versions.kt').read_text()
assert re.search(r'baseVersionCode\s*=\s*43\b',versions),'Expected ARM64 code 432 base version 43'
assert re.search(r'baseVersionName\s*=\s*"0.5.8"',versions),'Wrong version name'
app=(ROOT/'app/build.gradle.kts').read_text()
assert 'applicationId = "org.fcitx.fcitx5.android"' in app
assert 'abiFilters += "arm64-v8a"' in app
for p in ROOT.rglob('*'):
    relative_parts = p.relative_to(ROOT).parts
    generated = relative_parts[0] == 'build' or (relative_parts[0] in {'app', 'lib', 'codegen', 'build-logic'} and 'build' in relative_parts)
    if '.git' in p.parts or '.gradle' in p.parts or generated or p.is_dir():
        continue
    if p.suffix.lower() in {'.p12','.pfx','.jks','.keystore'}:
        raise AssertionError(f'Private signing material must not ship in source: {p}')
    if p.stat().st_size > 100_000_000:
        raise AssertionError(f'Single file too large for GitHub: {p}')
# Guard calculator, native libraries and ONNX handwriting model by baseline digest.
manifest = json.loads((ROOT / 'tools/ci/v052-preserved-assets.json').read_text())
assert len(manifest['files']) == 31
for relative, expected in manifest['files'].items():
    candidate = ROOT / relative
    assert candidate.is_file() and hashlib.sha256(candidate.read_bytes()).hexdigest() == expected, \
        f'0.5.2 preserved component changed: {relative}'
print('Precompiled Android runtime source check: 0.5.8/432, %d ARM64 native libraries; runtime assets present; no signing keys'%len(libs))
print('0.5.2 preserved calculator/native/model SHA256 checks:',len(manifest['files']))
