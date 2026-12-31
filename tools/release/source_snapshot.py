"""Export a fresh history-free source directory. Never copy local state or signing material."""
from pathlib import Path
import hashlib, re, shutil, subprocess, sys
ROOT = Path(__file__).resolve().parents[2]
DIRECTORIES = ('app/', 'review/auto/M-23b/fixture-app/src/', 'baselineprofile/', 'macrobenchmark/', 'build-logic/', 'codegen/',
               'gradle/', 'lib/', 'desktop/', 'patches/', 'tools/', 'tests/ci/', 'docs/native70/', 'docs/assets70/')
FILES = {'.gitattributes', '.gitignore', '.gitmodules', 'gradlew', 'gradlew.bat', 'LICENSE',
         'build.gradle.kts', 'settings.gradle.kts', 'gradle.properties', 'RESOURCE_LICENSES.md',
         'docs/interop70.md', 'docs/celestial-motion.md', 'docs/theme-clearance-20261216.md',
         'docs/RELEASE70.md', 'review/auto/M-23b/fixture-app/AndroidManifest.xml',
         'review/auto/M-23b/fixture-app/build.sh', 'docs/development-v058/apk-budget-20261124.md',
         'docs/development-v058/iteration18/nine-key-20261022/android-build-manifest.json'}
FILES.update({
    '.github/FUNDING.yml',
    'CHANGELOG.md',
    'CONTRIBUTING.md',
    'DATA-RIGHTS.md',
    'README.de.md',
    'README.en.md',
    'README.fr.md',
    'README.ja.md',
    'README.ko.md',
    'README.md',
    'README.ru.md',
    'README.zh-TW.md',
    'data/seesea-evaluation/LICENSE',
    'data/seesea-evaluation/README.md',
    'docs/BACKUP_NAMING.md',
    'docs/COMPACT-KEYBOARD.md',
    'docs/HANDWRITING-CASIA-RESEARCH.md',
    'docs/HANDWRITING-FUSION-REPLAY.md',
    'docs/INPUT-QUALITY-24.md',
    'docs/INTEGRATION.md',
    'docs/KEYBOARD-LIFT.md',
    'docs/QWEN-ASR-COMPRESSION.md',
    'docs/RELEASE-CHECKLIST.md',
    'docs/RELEASE72.md',
    'docs/UPDATES.md',
    'examples/candidates/CandidateExample.kt',
    'examples/candidates/run.gradle',
    'tests/backup/test_verify_backup_name.py',
    'tests/handwriting/CommonReplay.java',
    'tests/handwriting/ConsensusReplay.java',
    'tests/handwriting/DirectionBench.java',
    'tests/handwriting/FusionReplay.java',
    'tests/handwriting/HandwritingDecisionTest.java',
    'tests/handwriting/InkLineCount.java',
    'tests/handwriting/PotFeatures.java',
    'tests/handwriting/SingleGlyphDecoderTest.java',
    'tests/keyboard/CommaBench.java',
    'tests/keyboard/KeyboardViewportSizingTest.java',
    'tests/lifecycle/test_lifecycle_contracts.py',
    'tests/tablet/run_editor_restore_host_tests.py',
    'tests/theme/GlassPolicyTest.java',
})
PRIVATE = re.compile(r'(?i)(?:^|/)(?:local-support|\.gradle|\.git|__pycache__|local\.properties|\.env)(?:/|$)|\.(?:p12|pfx|dpapi|keystore|jks|apk|log|pem|key)$')
SECRET = re.compile(rb'-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----|gh[pousr]_[A-Za-z0-9]{34,}|sk-(?:proj-)?[A-Za-z0-9_-]{42,}')


def archive_readme(version):
    return (f'# Seesea {version}\n\n[Build, test and signing guide](docs/RELEASE70.md) · [License](LICENSE)\n').encode()


def export(dest):
    if dest.exists() or ROOT in dest.parents:
        raise ValueError('Choose a new directory outside the checkout')
    raw = subprocess.check_output(['git','--no-optional-locks','ls-files','-z','--cached','--others','--exclude-standard'],cwd=ROOT)
    paths = sorted(set(raw.decode().strip('\0').split('\0')))
    hashes = []
    for name in paths:
        if name not in FILES and not name.startswith(DIRECTORIES):
            continue
        src = ROOT / name
        if not src.exists():
            continue
        if PRIVATE.search(name) or not src.is_file() or ROOT not in src.resolve().parents or src.is_symlink():
            raise ValueError(name)
        target = dest / name
        target.parent.mkdir(exist_ok=True,parents=True)
        digest = hashlib.sha256()
        prev = b''
        with src.open('rb') as stream, target.open('xb') as output:
            while chunk := stream.read(1024*1024):
                if chunk.startswith(b'version https://git-lfs.github.com/spec/v1') or SECRET.search(prev+chunk):
                    raise ValueError('Suspicious content: '+name)
                prev = chunk[-128:]
                digest.update(chunk)
                output.write(chunk)
        shutil.copymode(src,target)
        hashes.append(f'{digest.hexdigest()}  {name}\n')
    if not list((dest/'tools/apk-local-maven').rglob('*.aar')):
        raise ValueError('Local AAR missing')
    if not (dest/'README.md').is_file():
        raise ValueError('Public README missing')
    (dest/'SHA256SUMS.source').write_bytes(''.join(hashes).encode())
    print(f'{len(hashes)} files exported')
if __name__ == '__main__':
    export(Path(sys.argv[1]).resolve())
