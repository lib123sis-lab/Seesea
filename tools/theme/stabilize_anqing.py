"""Prepare the silent Anqing video loop before packaging. Requires OpenCV, NumPy and Pillow."""
import argparse
from hashlib import sha256
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageSequence

ORIGINAL = "5d62cf66e62b8b839a13a1ba84b2b08a73bef2c29f2717788fee4a21173470b7"


def stabilize(source, dest):
    if sha256(source.read_bytes()).hexdigest() != ORIGINAL:
        raise ValueError("Expected the original 35-frame 768x576 Anqing clip")
    with Image.open(source) as stream:
        frames = [np.array(frame.convert("RGB")) for frame in ImageSequence.Iterator(stream)]
    # The final pan moves the sun over 40 px. Exclude it rather than overscaling
    # every frame. Measure shake on the sun instead of tracking moving vessels.
    gray = [cv2.cvtColor(f, cv2.COLOR_RGB2GRAY) for f in frames[:26]]
    template = gray[10][180:280, 350:450]
    stable = []
    for frame, probe in zip(frames, gray):
        response = cv2.matchTemplate(probe[160:300, 330:470], template, cv2.TM_CCOEFF_NORMED)
        _, score, _, (x, y) = cv2.minMaxLoc(response)
        if score < .96 or max(abs(x - 20), abs(y - 20)) > 14:
            raise ValueError("Unreliable tracking")
        left, top = x, y - 5
        stable.append(cv2.resize(frame[top:top + 546, left:left + 728], (768, 576)))
    # Overlap both ends at the original cadence. Never play the river backwards.
    overlap = 5
    loop = stable[overlap:-overlap]
    for idx in range(overlap):
        weight = (idx + 1) / (overlap + 1)
        loop.append(cv2.addWeighted(stable[idx - overlap], 1 - weight, stable[idx], weight, 0))
    images = [Image.fromarray(frame) for frame in loop]
    images[0].save(dest, save_all=True, append_images=images[1:], quality=86,
                   duration=[83, 84, 83] * 7, loop=0, method=5)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("dest", type=Path)
    args = parser.parse_args()
    if args.dest.exists():
        parser.error("Output already exists")
    stabilize(args.source, args.dest)
