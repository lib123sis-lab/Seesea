"""Freeze source assets and compare shipped bytes without exporting local support data."""
import argparse
import hashlib
import json
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets"
LOCK = ROOT / "docs/assets70/assets.json"
PINS = {
    "handwriting/handwritten/model.ncnn.param": "8c4d0e594d8a4644fb97411d2b6335f55fed2e1b37057bc88fced724295902a3",
    "handwriting/handwritten/model.ncnn.bin": "86a4802e3c8b2ddf1180f3de361546517d708674381e58b3d10b766dc8fba49e",
    "handwriting/handwritten/charset.json": "31f5700027c8692122cec5281d12c6382506b36d56075331cd73718f624d4ed2",
    "translation/Hy-MT2-1.8B-1.25Bit.gguf": "27b50a028f454891d3a38368bd8e3517f2c5d17c8196c881361f40dc095b7601",
    "translation/pp-ocrv5-det.onnx": "a431985659dc921974177a95adcfbb90fd9e51989a5e04d70d0b75f597b6e61d",
    "handwriting/rec.onnx": "da72dc72ca4dc220df0dfde68c1dedc31c58d3e76a25871122e5056227d50092",
    "voice/qwen3-asr/conv_frontend.onnx": "4be5a99e302566bfa94af3ae394764da02fc141693d70b849531f284ff954a4b",
    "voice/qwen3-asr/encoder.int8.onnx": "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9",
    "voice/qwen3-asr/decoder.int8.onnx": "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771",
    "voice/qwen3-asr/tokenizer/merges.txt": "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5",
    "voice/qwen3-asr/tokenizer/vocab.json": "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910",
    "voice/qwen3-asr/tokenizer/tokenizer_config.json": "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c",
}
REQUIRED = {
    "licenses/Wikimedia-pinyin.txt", "release-notes.txt",
    "handwriting/youmo/char_image.ort",
    "handwriting/youmo/char_path.ort",
    "handwriting/youmo/chars.txt",
    "handwriting/youmo/LICENSE-scikit-image.txt",
    "handwriting/youmo/manifest.txt",
    "handwriting/youmo/prior.data",
    "voice/edit/system.txt",
    "voice/edit/voice-clean.gguf",
    "licenses/MIT-jieba.txt", "licenses/ranking-sources.txt", "voice/NOTICE.txt",
    "voice/LICENSE-APACHE-2.0.txt", "licenses/MIT-silero-vad.txt",
    "licenses/OFL-Noto-Serif-CJK.txt", "licenses/OFL-LXGW-WenKai.txt", "fonts/SOURCES.txt",
    "translation/Hy-MT2-LICENSE.txt", "translation/SEESEA-NOTICE.txt",
    "handwriting/SOURCES.txt", "handwriting/PADDLE-LICENSE-APACHE-2.0.txt",
    "handwriting/ORT-LICENSE-MIT.txt", "licenses/onnxruntime-1.22.0-ThirdPartyNotices.txt",
    "handwriting/TEGAKI-LICENSE-LGPL-2.1.txt", "handwriting/ZINNIA-LICENSE-BSD.txt",
    "dictionaries/LICENSE-GPL-3.0.txt", "dictionaries/SOURCES.md", "theme/credits.txt",
    "translation/Hy-MT2-1.8B-1.25Bit.gguf", "lexicon/full.slx",
}


def digest(stream):
    value = hashlib.sha256()
    for index, chunk in enumerate(iter(lambda: stream.read(1024 * 1024), b"")):
        if not index and chunk.startswith(b"version https://git-lfs.github.com/spec/"):
            raise ValueError("Git LFS pointer encountered, restore asset bytes before verification")
        value.update(chunk)
    return value.hexdigest()


def inventory():
    files = {}
    for path in ASSETS.rglob("*"):
        if path.is_file():
            with path.open("rb") as stream:
                files[path.relative_to(ASSETS).as_posix()] = digest(stream)
    with zipfile.ZipFile(ASSETS / "voice/model-qwen3-asr.zip") as archive:
        for name in archive.namelist():
            with archive.open(name) as stream:
                files["voice/qwen3-asr/" + name] = digest(stream)
    expected = dict(PINS)
    manifest = json.loads((ASSETS / "lexicon/manifest.json").read_text("utf-8"))
    expected.update(manifest["inputs"])
    expected.update({"lexicon/" + k: v for k, v in manifest["outputs"].items()})
    catalog = json.loads((ASSETS / "handwriting/model-catalogue.json").read_text("utf-8"))
    expected.update({"handwriting/" + row["name"]: row["sha256"] for row in catalog["files"]})
    compare(files, expected)
    if REQUIRED - files.keys():
        raise ValueError(sorted(REQUIRED - files.keys()))
    return files


def compare(actual, expected):
    differences = [k for k in expected if actual.get(k) != expected[k]]
    if differences:
        raise ValueError("Missing or changed: " + ", ".join(sorted(differences)))


def verify_apk(path, files, qa_shared_asr=False):
    with zipfile.ZipFile(path) as apk:
        names = [n[7:] for n in apk.namelist() if n.startswith("assets/") and not n.endswith("/")]
        if len(names) != len(set(names)):
            raise ValueError("Duplicate asset name")
        actual = {}
        for name in set(names) & files.keys():
            with apk.open("assets/" + name) as stream:
                actual[name] = digest(stream)
        required = REQUIRED | set(PINS) | {k for k in files if k.startswith(("theme/landmark/", "theme/scenery/"))}
        expected = {k: files[k] for k in required | actual.keys()}
        if qa_shared_asr:
            # Only the APK in this explicit experiment may differ. Never alter the source lock.
            decoder = "voice/qwen3-asr/decoder.int8.onnx"
            entry = apk.getinfo("assets/" + decoder)
            if entry.file_size != 640444264 or entry.compress_type != zipfile.ZIP_STORED:
                raise ValueError("Unexpected QA decoder length or compression")
            expected[decoder] = "6d378c92da48cc264c6c523f6b616b0ae78d968113e2ea3499de45c00829c569"
        compare(actual, expected)
        print(f"APK matching assets: {len(actual)}, additional generated/local/dependency assets: {len(names)-len(actual)}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--write-lock", action="store_true")
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--qa-shared-asr", action="store_true",
                        help="Check the pinned shared-embedding decoder in an isolated QA APK")
    args = parser.parse_args()
    if args.qa_shared_asr and (not args.apk or args.write_lock):
        parser.error("--qa-shared-asr requires --apk and cannot change the source lock")
    current = inventory()
    if args.apk:
        verify_apk(args.apk, current, args.qa_shared_asr)
    if args.write_lock:
        LOCK.write_bytes((json.dumps(current, sort_keys=True, indent=2, ensure_ascii=False) + "\n").encode())
    else:
        previous = json.loads(LOCK.read_text("utf-8"))
        compare(current, previous)
        compare(previous, current)
    print(f"Verified {len(current)} source and extracted assets")
