#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Verify actual bundled handwriting files using the production streaming reader.

Does not run inference or report memory/power improvement. Never writes model files.
"""
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

root=Path(__file__).resolve().parents[2]
assets=root/'app/src/main/assets/handwriting'
catalogue=json.loads((assets/'model-catalogue.json').read_text())
assert catalogue['version']==1
assert [entry['name'] for entry in catalogue['files']]==['rec.onnx','characters.txt','handwriting-zh_CN.model']
arguments=[]
for entry in catalogue['files']:
    path=assets/entry['name']
    assert path.stat().st_size==entry['bytes']
    assert hashlib.sha256(path.read_bytes()).hexdigest()==entry['sha256']
    arguments += [str(path),str(entry['bytes']),entry['sha256']]
with tempfile.TemporaryDirectory(prefix='handwriting-model-read-') as directory:
    subprocess.run(['javac','-encoding','UTF-8','-d',directory,
        str(root/'app/src/main/java/org/fcitx/fcitx5/android/input/handwriting/offline/BundledModelVerifier.java'),
        str(root/'tests/handwriting/BundledModelVerifierTest.java')],check=True)
    subprocess.run(['java','-cp',directory,'BundledModelVerifierTest',*arguments],check=True)
print('PASS actual three-file size/SHA verification; no inference, deletion, APK or private data')
