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
            if name.startswith(("assets/voice/qwen3-asr/", "assets/voice/sensevoice/", "assets/voice/vad/"))
            or name.endswith("/libsherpa-onnx-jni.so")}


def verify(old, new):
    if not 0 < new.stat().st_size <= 2_147_483_647:
        raise ValueError("Signed APK exceeds the single release asset limit or is empty")
    with zipfile.ZipFile(old) as baseline, zipfile.ZipFile(new) as apk:
        previous = recognition(baseline)
        current = recognition(apk)
        # Pin both SenseVoice assets and retain the previous VAD and native runtime.
        expected = {name: value for name, value in previous.items()
                    if name.startswith("assets/voice/vad/") or name.endswith("/libsherpa-onnx-jni.so")}
        if not any(k.startswith("assets/voice/vad/") for k in expected) or not any(
                k.endswith("/libsherpa-onnx-jni.so") for k in expected):
            raise ValueError("Incomplete reference runtime")
        expected.update({
            "assets/voice/sensevoice/model.int8.onnx": "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51",
            "assets/voice/sensevoice/tokens.txt": "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc",
        })
        if current != expected or any(k.startswith("assets/voice/model-") for k in apk.namelist()):
            raise ValueError("Missing, duplicated or unexpected speech recognition payload")
        if len(set(apk.namelist())) != len(apk.namelist()):
            raise ValueError("Duplicate APK members")
        if any(n.startswith("assets/voice/edit/") or n.endswith("/libseesea_edit.so") for n in apk.namelist()):
            raise ValueError("Unexpected legacy dictation payload")
        parts = {}
        for entry in apk.infolist():
            path = entry.filename.split("/")
            if path[0] in ("assets", "lib") and len(path) > 2:
                group = "/".join(path[:2])
            else:
                group = "android"
            parts[group] = parts.get(group, 0) + entry.compress_size
        parts["headers_padding_and_signing"] = new.stat().st_size - sum(parts.values())
        folder = "assets/handwriting/youmo/"
        manifest = apk.read(folder + "manifest.txt").decode().splitlines()
        for name in ("char_path.ort", "char_image.ort", "prior.data", "chars.txt"):
            if digest(apk, folder + name) + "  " + name not in manifest:
                raise ValueError("Changed handwriting asset " + name)
    with new.open("rb") as f:
        return dict(size=new.stat().st_size, remaining=2_147_483_647-new.stat().st_size,
                    sha256=hashlib.file_digest(f, "sha256").hexdigest(), recognition=current, model="SenseVoiceSmall", parts=parts)


if __name__ == "__main__":
    print(json.dumps(verify(Path(sys.argv[1]), Path(sys.argv[2])), indent=2))
