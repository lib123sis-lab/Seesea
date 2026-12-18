#!/usr/bin/env python3
"""Fail closed on package, original signing certificate, version and assets.

Does not claim physical device compatibility or real-world recognition accuracy.
"""
import argparse
import hashlib
import json
import os
import pathlib
import re
import subprocess
import zipfile
from audit_descriptor import validate_descriptor

ROOT = pathlib.Path(__file__).resolve().parents[2]
EXPECTED_PACKAGE = 'org.fcitx.fcitx5.android.debug'
EXPECTED_CODE = 522
EXPECTED_NAME = '0.6.0'
# SHA-256 of the 0.5.2 personal signing certificate (public, not a secret).
EXPECTED_CERT = '1ade245f980d9f6b16addb3767552a93d84248d6bb094d7f5f31ff4a89405dc2'


def sha256_file(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def validate_external_dictionaries(names):
    """APK names, also usable against the real Gradle merged-assets output."""
    excluded = [f'usr/share/fcitx5/pinyin/dictionaries/{name}.dict'
                for name in ('personal-cn', 'daily-cn', 'modern-cn')]
    excluded += ['dictionaries/' + name for name in (
        'daily-vocabulary.tsv', 'personal-vocabulary.tsv', 'music-vocabulary.tsv',
        'hotwords.tsv', 'v056-daily-source.txt', 'v056-additions-source.txt', 'daily-customphrase')]
    excluded += ['voice/vocabulary-v054.json']
    for name in excluded:
        assert 'assets/' + name not in names, f'Optional dictionary copy bundled: {name}'
    for name in ('usr/share/libime/sc.dict', 'usr/share/libime/zh_CN.lm'):
        assert 'assets/' + name in names, f'Core Chinese asset missing: {name}'


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('apk', type=pathlib.Path)
    parser.add_argument('--build-tools', type=pathlib.Path, required=True)
    parser.add_argument('--pre-sign', action='store_true', help='Audit build output before local personal-key signing')
    parser.add_argument('--expected-cert', default=EXPECTED_CERT, help='Expected certificate SHA-256 for a locally signed preview; default preserves historical audit behavior')
    parser.add_argument('--expected-version-code', type=int, default=EXPECTED_CODE)
    parser.add_argument('--expected-version-name', default=EXPECTED_NAME)
    args = parser.parse_args()
    assert args.apk.is_file(), 'Signed APK missing'
    assert re.fullmatch(r'[a-fA-F0-9]{64}', args.expected_cert), 'Invalid expected signing certificate'
    def build_tool(name):
        suffix = '.bat' if name == 'apksigner' else '.exe'
        return args.build_tools / (name + suffix if os.name == 'nt' else name)

    aapt2 = build_tool('aapt2')
    apksigner = build_tool('apksigner')
    zipalign = build_tool('zipalign')
    badging = subprocess.check_output([str(aapt2), 'dump', 'badging', str(args.apk)], text=True)
    sign = subprocess.check_output([str(apksigner), 'verify', '--verbose', '--print-certs', str(args.apk)], text=True)
    subprocess.run([str(zipalign), '-c', '-P', '16', '4', str(args.apk)], check=True)

    def match(pattern, source):
        value = re.search(pattern, source)
        assert value, f'Expected metadata not present: {pattern}'
        return value[1]

    package = match(r"package: name='([^']+)'", badging)
    code = int(match(r"versionCode='(\d+)'", badging))
    version_name = match(r"versionName='([^']+)'", badging)
    cert = match(r'certificate SHA-256 digest: ([a-fA-F0-9]+)', sign).lower()
    assert package == EXPECTED_PACKAGE, f'Wrong package: {package}'
    assert code == args.expected_version_code, f'Wrong versionCode: {code}'
    assert version_name == args.expected_version_name, f'Wrong versionName: {version_name}'
    assert "native-code: 'arm64-v8a'" in badging, 'Expected ARM64 only'
    if not args.pre_sign:
        assert cert == args.expected_cert.lower(), f'Certificate mismatch: {cert}'
    assert 'Verified using v2 scheme (APK Signature Scheme v2): true' in sign, 'v2 signing missing'

    # Audit the *merged APK manifest*, not only app/src/main/AndroidManifest.xml.
    # This catches permissions injected transitively by libraries or variants.
    permissions = set(re.findall(r"uses-permission(?:-sdk-23)?: name='([^']+)'", badging))
    expected_permissions = {
        'android.permission.INTERNET',  # only requested HTTPS downloads and opted-in LAN sync
        'android.permission.VIBRATE',
        'android.permission.POST_NOTIFICATIONS',
        'android.permission.RECORD_AUDIO',
        'android.permission.FOREGROUND_SERVICE',
        'android.permission.FOREGROUND_SERVICE_MICROPHONE',
        'android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE',
        'android.permission.CHANGE_NETWORK_STATE',
        package + '.permission.PLUGIN',
    }
    missing = expected_permissions - permissions
    unexpected = permissions - expected_permissions
    assert not missing, f'APK is missing required permissions: {sorted(missing)}'
    assert not unexpected, f'APK contains unreviewed permissions: {sorted(unexpected)}'

    assets = ROOT / 'app/src/main/assets'
    libs = list((ROOT / 'app/src/main/jniLibs/arm64-v8a').glob('*.so'))
    assert len(libs) >= 20, f'Expected native runtime libraries, found {len(libs)}'
    with zipfile.ZipFile(args.apk) as apk:
        assert apk.testzip() is None, 'APK ZIP CRC failed'
        names = set(apk.namelist())
        assert all(n.split('/')[1] == 'arm64-v8a' for n in names if n.startswith('lib/') and n.endswith('.so')), 'Unexpected ABI packed'
        for name in ('theme/v057/mascots.png', 'theme/v057/mascots.json'):
            assert hashlib.sha256(apk.read('assets/' + name)).hexdigest() == sha256_file(assets / name), f'Mascot source mismatch {name}'
        for path in libs:
            entry = 'lib/arm64-v8a/' + path.name
            assert entry in names, f'Missing native library {entry}'
            assert hashlib.sha256(apk.read(entry)).hexdigest() == sha256_file(path), f'Native library changed: {entry}'
        validate_external_dictionaries(names)
        for name in ('usr/share/libime/sc.dict', 'usr/share/libime/zh_CN.lm', 'handwriting/rec.onnx', 'handwriting/handwriting-zh_CN.model', 'theme/adelie/settings-penguin.png', 'theme/liukanshan/portrait.png', 'translation/manifest.json', *[f'translation/{pair}/{filename}' for pair in ('zh-en', 'en-zh') for filename in ('encoder_model_quantized.onnx', 'decoder_model_merged_quantized.onnx', 'tokenizer.tsv', 'normalizer.bin')]):
            entry = 'assets/' + name
            assert entry in names, f'Missing app asset {entry}'
            assert hashlib.sha256(apk.read(entry)).hexdigest() == sha256_file(assets / name), f'Asset mismatch: {name}'
        descriptor = json.loads(apk.read('assets/descriptor.json'))
        validate_descriptor(descriptor)
        checked = 0
        for name, digest in descriptor['files'].items():
            if digest:
                entry = 'assets/' + name
                assert entry in names, f'Descriptor entry missing in APK: {entry}'
                assert hashlib.sha256(apk.read(entry)).hexdigest() == digest, f'Descriptor hash mismatch {entry}'
                checked += 1
    print(json.dumps({'package': package, 'versionCode': code, 'versionName': version_name, 'certificateSha256': cert,
                      'nativeLibrariesUnchanged': len(libs), 'descriptorFilesVerified': checked,
                      'bytes': args.apk.stat().st_size, 'apkSha256': sha256_file(args.apk),
                      'personalCertificateVerified': not args.pre_sign,
                      'deviceUpgradeTestPerformed': False, 'mergedManifestPermissions': sorted(permissions)}, indent=2))


if __name__ == '__main__':
    main()
