#!/usr/bin/env python3
"""Finalize one verified local Android build using the *existing* private preview key.

No GitHub Actions, upload, device install, or access to the private key by ChatGPT.
Refuse stale source/evidence and publish an APK only after both signer and full
post-sign asset/certificate audit succeed.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

PREVIEW_CERT = '649944353ed095ff62d4a022849653eae5943c8b12c55132b5fccb21407d3d7f'


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def within(path, root):
    try:
        path.resolve().relative_to(root.resolve())
        return True
    except ValueError:
        return False


def check_evidence(path, intermediate, head, version_name='0.6.0'):
    doc = json.loads(path.read_text(encoding='utf-8-sig'))
    # Explicit checks rather than assert: must also reject stale evidence under python -O.
    for passed, message in (
        (doc.get('exitCode') == 0, 'Gradle build did not succeed'),
        (doc.get('sourceCommit') == head, 'Build was made from a different Git commit'),
        (doc.get('sourceDirty') is False, 'Build worktree was not clean'),
        (doc.get('versionName') == version_name, 'Wrong build version'),
    ):
        if not passed:
            raise ValueError(message)
    artifacts = doc.get('artifacts')
    if not isinstance(artifacts, list) or len(artifacts) != 1:
        raise ValueError('Expected exactly one intermediate APK')
    artifact = artifacts[0]
    for passed, message in (
        (Path(artifact['path']).resolve() == intermediate.resolve(), 'Evidence references a different APK'),
        (artifact['bytes'] == intermediate.stat().st_size, 'Intermediate APK size changed'),
        (isinstance(artifact['sha256'], str) and re.fullmatch(r'[a-f0-9]{64}', artifact['sha256']), 'Invalid intermediate digest'),
        (digest(intermediate) == artifact['sha256'], 'Intermediate APK hash changed'),
    ):
        if not passed:
            raise ValueError(message)
    return doc


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--intermediate', type=Path, required=True)
    parser.add_argument('--evidence', type=Path, required=True, help='build_current.ps1 android-build/result.json')
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--build-tools', type=Path, required=True)
    parser.add_argument('--keystore', type=Path, required=True)
    parser.add_argument('--password-file', type=Path, required=True)
    parser.add_argument('--alias', required=True)
    parser.add_argument('--expected-version-code', type=int, default=522)
    parser.add_argument('--expected-version-name', default='0.6.0')
    parser.add_argument('--repo-root', type=Path, default=Path(__file__).resolve().parents[2])
    args = parser.parse_args(argv)
    root = args.repo_root.resolve()
    intermediate = args.intermediate.resolve()
    output = args.output.resolve()
    try:
        if output.suffix.lower() != '.apk' or output == intermediate:
            raise ValueError('Output must be a new, separate APK path')
        if output.exists():
            raise ValueError('Refusing to replace an existing APK')
        for source in (intermediate, args.evidence, args.keystore, args.password_file):
            if not source.is_file():
                raise ValueError('Required build evidence or private local input missing')
        for secret in (args.keystore, args.password_file):
            if within(secret, root):
                raise ValueError('Keystore/password must be outside the Git working tree')
        if not re.fullmatch(r'[a-zA-Z0-9_.-]{1,128}', args.alias):
            raise ValueError('Invalid signing alias')
        if not (root / 'tools/build/sign_apk.py').is_file() or not (root / 'tools/ci/audit_cloud_apk.py').is_file():
            raise ValueError('Missing real signing or audit helper in repository')
        head = subprocess.check_output(['git', '-C', str(root), 'rev-parse', 'HEAD'], text=True).strip()
        if not re.fullmatch('[a-f0-9]{40}', head):
            raise ValueError('Git HEAD is not a 40-character commit SHA')
        clean = subprocess.check_output(['git', '-C', str(root), 'status', '--porcelain'], text=True)
        if clean.strip():
            raise ValueError('Refusing to sign from a dirty worktree')
        check_evidence(args.evidence, intermediate, head, args.expected_version_name)
        output.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix='penguin-verified-preview-', dir=output.parent) as temporary:
            staged = Path(temporary) / 'candidate-do-not-install.apk'
            subprocess.run([
                sys.executable, str(root / 'tools/build/sign_apk.py'), str(intermediate), str(staged),
                '--build-tools', str(args.build_tools), '--keystore', str(args.keystore),
                '--password-file', str(args.password_file), '--alias', args.alias,
                '--expected-cert-sha256', PREVIEW_CERT,
            ], check=True)
            subprocess.run([
                sys.executable, str(root / 'tools/ci/audit_cloud_apk.py'), str(staged),
                '--build-tools', str(args.build_tools), '--expected-cert', PREVIEW_CERT,
                '--expected-version-code', str(args.expected_version_code),
                '--expected-version-name', args.expected_version_name,
            ], check=True)
            if not staged.is_file() or staged.stat().st_size == 0:
                raise ValueError('Signed and audited candidate missing')
            if output.exists():
                raise ValueError('Output path appeared during verification; refusing overwrite')
            os.rename(staged, output)
        print(json.dumps({
            'status': 'locally signed and audited (not installed)',
            'sourceCommit': head, 'versionName': args.expected_version_name, 'versionCode': args.expected_version_code,
            'package': 'org.fcitx.fcitx5.android.debug',
            'certificateSha256': PREVIEW_CERT, 'apkSha256': digest(output),
            'output': str(output), 'deviceInstallVerified': False,
            'originalV056UpgradeCompatible': False,
        }, ensure_ascii=False, indent=2))
    except (ValueError, AssertionError) as error:
        parser.error(str(error))


if __name__ == '__main__':
    main()
