#!/usr/bin/env python3
"""Compile supplemental v0.5.4 native Pinyin packs with distro libime tools.

Performs baseline exclusion, native encode/decode round trips, exact content checks;
never touches other dictionaries, user learning history or the base language model.
"""
import argparse
import os
import pathlib
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
ASSETS = ROOT / 'app/src/main/assets'


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--converter', default='libime_pinyindict')
    args = parser.parse_args()
    converter = shutil.which(args.converter)
    if not converter:
        sys.exit('libime_pinyindict missing: install libime-bin first')
    converter = str(pathlib.Path(converter).resolve())

    # Required baseline pack is carried over byte-for-byte from v0.5.2. A
    # non-existent sc.dict is not assumed to exist or silently fabricated.
    modern = ASSETS / 'usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict'
    assert modern.is_file(), f'Bundled baseline dictionary missing: {modern}'
    subprocess.run([converter, '-d', str(modern), '/tmp/fcitx-modern-v054.txt'], check=True)
    sc = ASSETS / 'usr/share/fcitx5/pinyin/dictionaries/sc.dict'
    if sc.exists():
        subprocess.run([converter, '-d', str(sc), '/tmp/fcitx-sc-v054.txt'], check=True)
    else:
        print('Bundled sc.dict absent: excluding modern-cn.dict baseline only')

    # Package dependencies are normally discoverable without LD_LIBRARY_PATH.
    # Pass a system library path for compatibility with existing script CLI.
    libdir = pathlib.Path('/usr/lib/x86_64-linux-gnu')
    if not libdir.exists():
        sys.exit('Expected Ubuntu x86_64 native library directory is unavailable')
    subprocess.run([sys.executable, str(ROOT / 'tools/lexicon/finalize_v054.py'),
                    '--converter', converter, '--library-dir', str(libdir)],
                   cwd=ROOT, check=True)

    for n in ('personal-cn', 'daily-cn'):
        output = ASSETS / f'usr/share/fcitx5/pinyin/dictionaries/{n}.dict'
        assert output.stat().st_size > 100, f'Compiled dictionary missing/empty: {output}'
        print(f'Compiled {n}: {output.stat().st_size} bytes')


if __name__ == '__main__':
    main()
