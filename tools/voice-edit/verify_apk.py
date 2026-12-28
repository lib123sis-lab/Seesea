"""Run with Python 3.11+ and the previous and proposed signed release APKs."""
import hashlib
import json
import sys
import zipfile
from pathlib import Path


def digest(archive, name):
    with archive.open(name) as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def recognition(archive):
    return {name: digest(archive, name) for name in archive.namelist()
            if name.startswith(("assets/voice/qwen3-asr/", "assets/voice/vad/"))
            or name.endswith("/libsherpa-onnx-jni.so")}


def verify(old, new):
    if not 0 < new.stat().st_size < 2**31:
        raise ValueError("Unexpected APK size for a single GitHub asset")
    with zipfile.ZipFile(old) as baseline, zipfile.ZipFile(new) as apk:
        previous = recognition(baseline)
        if len(previous) < 8 or recognition(apk) != previous:
            raise ValueError("Incomplete or changed recognition payload")
        if len(set(apk.namelist())) != len(apk.namelist()):
            raise ValueError("Duplicate APK members")
        model = "assets/voice/edit/voice-clean.gguf"
        info = apk.getinfo(model)
        if info.compress_type != zipfile.ZIP_STORED or info.file_size != 396704800:
            raise ValueError("Dictation model is unavailable for direct mmap")
        if digest(apk, model) != "110eadf7ff1c75c25c010e9401ebf0865d6867c584146d5899a575a3f813e2ec":
            raise ValueError("Changed dictation weights")
        apk.getinfo("lib/arm64-v8a/libseesea_edit.so")
        folder = "assets/handwriting/youmo/"
        manifest = apk.read(folder + "manifest.txt").decode().splitlines()
        for name in ("char_path.ort", "char_image.ort", "prior.data", "chars.txt"):
            if digest(apk, folder + name) + "  " + name not in manifest:
                raise ValueError("Changed handwriting asset " + name)
    with new.open("rb") as f:
        return dict(size=new.stat().st_size, remaining=2**31-new.stat().st_size,
                    sha256=hashlib.file_digest(f, "sha256").hexdigest(), recognition=previous)


if __name__ == "__main__":
    print(json.dumps(verify(Path(sys.argv[1]), Path(sys.argv[2])), indent=2))
