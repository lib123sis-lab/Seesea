"""Check an assembled Seesea APK against the current tree. Does not sign or publish."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile


ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets"
LOCAL = ROOT / "app/local-support/assets/support"
VOICE = ROOT / "app/build/generated/bundledVoice/assets/voice/sensevoice"
MAPPED_HANDWRITING_MODELS = (
    "handwriting/youmo/char_image.ort",
    "handwriting/youmo/char_path.ort",
    "handwriting/rec.onnx",
)


def digest(stream):
    with stream:
        return hashlib.file_digest(stream, "sha256").digest()


def check_asset(archive, name, path):
    entry = archive.getinfo("assets/" + name)
    # AssetManager.openFd cannot expose a compressed entry for memory mapping.
    if name in MAPPED_HANDWRITING_MODELS and (
        entry.compress_type != zipfile.ZIP_STORED or entry.compress_size != entry.file_size
    ):
        raise ValueError(f"Expected ZIP_STORED for mapped handwriting model: {name}")
    if (not entry.file_size or entry.file_size != path.stat().st_size
            or digest(path.open("rb")) != digest(archive.open(entry))):
        raise ValueError(f"Asset does not match source: {name}")


def check_engine_configs(archive):
    files = json.loads(archive.read("assets/descriptor.json"))["files"]
    prefixes = ("usr/share/fcitx5/addon/", "usr/share/fcitx5/inputmethod/")
    configs = {key for key in files if key.startswith(prefixes) and key.endswith(".conf")}
    required = {prefixes[0] + name + ".conf" for name in ("androidkeyboard", "androidfrontend", "pinyin")}
    required.add(prefixes[1] + "pinyin.conf")
    if not required <= configs:
        raise ValueError(f"Missing startup descriptors: {required - configs}")
    for path in sorted(configs):
        data = archive.read("assets/" + path)
        if not data.strip() or hashlib.sha256(data).hexdigest() != files[path]:
            raise ValueError(f"Invalid startup configuration: {path}")
    return len(configs)


def check(apk):
    with zipfile.ZipFile(apk) as archive:
        names = set(archive.namelist())
        if len(names) != len(archive.infolist()):
            raise ValueError("Ambiguous ZIP entries")
        if any(n.startswith("assets/voice/edit/") or n.endswith("/libseesea_edit.so") for n in names):
            raise ValueError("Retired voice model or library in APK")
        descriptor = json.loads(archive.read("assets/descriptor.json"))
        if any(k == "tts" or k.startswith("tts/") for k in descriptor["files"]):
            raise ValueError("Speech assets must not be copied on keyboard startup")
        manifest = "assets/tts/moss/sha256.txt"
        if archive.read(manifest) != (ASSETS / "tts/moss/sha256.txt").read_bytes():
            raise ValueError("Unexpected speech manifest")
        records = archive.read(manifest).decode().splitlines()
        required = {"moss_tts_prefill.onnx", "moss_tts_decode_step.onnx", "moss_tts_global_shared_int8.data",
                    "moss_tts_local_fixed_sampled_frame.onnx", "moss_tts_local_fixed_sampled_frame_int8.data",
                    "moss_audio_tokenizer_decode_full.onnx", "moss_audio_tokenizer_decode_shared.data",
                    "tokenizer.model", "prompts.json"}
        for record in records:
            expected_hash, asset = record.split("  ")
            required.remove(asset)
            with archive.open("assets/tts/moss/" + asset) as stream:
                if hashlib.file_digest(stream, "sha256").hexdigest() != expected_hash:
                    raise ValueError("Invalid speech resource: " + asset)
        if required:
            raise ValueError(f"Missing speech resources: {sorted(required)}")
        if apk.stat().st_size > 2_147_483_647:
            raise ValueError("APK must stay below 2 GiB")
        print(f"Verified engine configurations: {check_engine_configs(archive)}")
        locked = json.loads((ROOT / "tools/native70/lock.json").read_text(encoding="utf-8"))["arm64"]
        expected_libs = {f"lib/arm64-v8a/{name}" for name in locked}
        libraries = {p for p in names if p.startswith("lib/") and p.endswith(".so")}
        if libraries != expected_libs:
            raise ValueError(f"APK library inventory mismatch: {sorted(libraries ^ expected_libs)}")
        for name in libraries:
            with archive.open(name) as stream:
                head = stream.read(20)
            if head[:6] != b"\x7fELF\x02\x01" or head[18:20] != b"\xb7\0":
                raise ValueError(name)
        paths = {p: ASSETS / p for p in [
            *MAPPED_HANDWRITING_MODELS,
            "handwriting/youmo/chars.txt",
            "handwriting/youmo/LICENSE-scikit-image.txt",
            "handwriting/youmo/manifest.txt",
            "handwriting/youmo/prior.data",
            "lexicon/manifest.json", "lexicon/readings.tsv", "lexicon/full.slx",
            "translation/Hy-MT2-1.8B-1.25Bit.gguf",
        ]}
        paths["theme/credits.txt"] = ASSETS / "theme/credits.txt"
        for group in ("scenery", "landmark"):
            folder = ASSETS / "theme" / group
            files = {path.relative_to(ASSETS).as_posix(): path for path in folder.rglob("*") if path.is_file()}
            packaged = {name.removeprefix("assets/") for name in names if name.startswith(f"assets/theme/{group}/")}
            if not files or set(files) != packaged:
                raise ValueError(f"Theme inventory mismatch in {group}: {set(files) ^ packaged}")
            paths.update(files)
        if any(name.startswith(("assets/voice/qwen3-asr/", "assets/voice/model-")) for name in names):
            raise ValueError("Unexpected old ASR assets or duplicate archive")
        for name in ["model.int8.onnx", "tokens.txt"]:
            paths["voice/sensevoice/" + name] = VOICE / name
        expected = {"wechat.png", "alipay.jpg", "wechat.png.uri", "alipay.jpg.uri"} if LOCAL.exists() else set()
        actual = {p.removeprefix("assets/support/") for p in names if p.startswith("assets/support/")}
        if actual != expected:
            raise ValueError("Unexpected or incomplete support files")
        for name in expected:
            paths["support/" + name] = LOCAL / name
        for name, path in paths.items():
            check_asset(archive, name, path)
        print(f"ARM64 ELF files: {len(libraries)}, verified assets: {len(paths)}, local support files: {len(actual)}")
        print(f"{apk.stat().st_size} bytes  SHA256 {digest(apk.open('rb')).hex()}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    check(parser.parse_args().apk)
