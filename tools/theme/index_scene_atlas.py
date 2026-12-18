#!/usr/bin/env python3
"""Index an 4x2 PNG or WebP atlas; never rewrite its image pixels."""
import argparse
import hashlib
import json
from pathlib import Path
from PIL import Image

POSES = ['standing', 'blink', 'waving', 'typing', 'writing', 'translation', 'headphones', 'sleeping']

def index(path):
    image = Image.open(path)
    if image.mode != 'RGBA':
        raise ValueError('Atlas must have an alpha channel')
    width, height = image.size
    frames = []
    alpha = image.getchannel('A')
    for i, pose in enumerate(POSES):
        left, top = (i % 4) * width // 4, (i // 4) * height // 2
        right, bottom = (i % 4 + 1) * width // 4, (i // 4 + 1) * height // 2
        box = alpha.crop((left, top, right, bottom)).point(lambda p: 255 if p > 128 else 0).getbbox()
        if box is None:
            raise ValueError(f'Empty {pose} cell')
        x0, y0, x1, y1 = box
        frames.append({'pose': pose, 'rect': [max(left, left+x0-3), max(top, top+y0-3),
            min(right, left+x1+3), min(bottom, top+y1+3)]})
    return {'width': width, 'height': height, 'sha256': hashlib.sha256(path.read_bytes()).hexdigest(),
        'frames': frames}

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('png', type=Path)
    args = parser.parse_args()
    target = args.png.with_suffix('.json')
    # Geometry alone cannot establish licensing, provenance or the props in an image.
    metadata = json.loads(target.read_text(encoding='utf-8')) if target.exists() else {}
    metadata.update(index(args.png))
    target.write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
