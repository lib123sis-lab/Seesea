#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Create a Linux host fixture from real assets, without optional Chinese packs."""
import argparse
from pathlib import Path
import shutil

parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--assets',required=True,type=Path)
parser.add_argument('--output',required=True,type=Path)
args=parser.parse_args()
# A fresh output avoids silently retaining optional dictionaries from older runs.
args.output.mkdir(parents=True,exist_ok=False)
(args.output/'usr/share').mkdir(parents=True)
shutil.copytree(args.assets/'usr/share/fcitx5',args.output/'usr/share/fcitx5',
                ignore=lambda path,names:['dictionaries'] if Path(path).name=='pinyin' else [])
(args.output/'usr/share/libime').symlink_to((args.assets/'usr/share/libime').resolve(),target_is_directory=True)
assert not (args.output/'usr/share/fcitx5/pinyin/dictionaries').exists()
print('Prepared actual base models and spell vocabulary; no optional Chinese dictionaries')
