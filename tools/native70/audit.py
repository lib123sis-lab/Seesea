"""Verify the Seesea ARM64 inventory and restore isolated upstream checkouts."""
import argparse
import configparser
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
LOCK = json.loads((HERE / "lock.json").read_text(encoding="utf-8"))
ABI = "arm64-v8a"


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def digest(stream):
    h = hashlib.sha256()
    for chunk in iter(lambda: stream.read(1 << 20), b""):
        h.update(chunk)
    return h.hexdigest()


def verify_files(files, expected, label):
    require(set(files) == set(expected), f"{label} missing or extra: {set(files) ^ set(expected)}")
    for name, file in files.items():
        with file.open("rb") as src:
            require(digest(src) == expected[name], f"{label} SHA256 mismatch: {name}")
    print(f"{label}: {len(files)} SHA256 matches")


def verify_jni_inputs(key, base):
    expected = LOCK["jni"][key]
    verify_files({name: base / name for name in expected}, expected, f"JNI {key}")


def verify_jni_symbols(nm, inputs):
    def symbols(lib, mode):
        output = subprocess.check_output([nm, "-D", "-P", mode, inputs[lib]], text=True)
        return {line.split()[0] for line in output.splitlines() if line.strip()}

    jni = "libnative-lib.so"
    exported = symbols(jni, "--defined-only")
    for method in ("pinyin_PinyinDictManager_pinyinDictConv", "table_TableManager_tableDictConv"):
        require(f"Java_org_fcitx_fcitx5_android_data_{method}" in exported, f"Missing JNI export: {method}")
    close = "_ZNSt6__ndk113basic_filebufIcNS_11char_traitsIcEEE5closeEv"
    require(close in symbols(jni, "--undefined-only"), "Missing JNI filebuf close import")
    require(close in symbols("libc++_shared.so", "--defined-only"), "C++ runtime missing filebuf close")
    print("JNI dictionary converters and C++ close provider verified")


def restore(base, item):
    path = base / item["path"]
    sha = item["commit"]
    url = item["url"]
    require(re.fullmatch(r"https://github\.com/[\w.-]+/[\w.-]+", url), "Unexpected URL")
    require(path.resolve().is_relative_to(base.resolve()), "Unexpected path")

    def git(*args):
        return subprocess.check_output(["git", "-C", str(path), *args], text=True).strip()

    if not path.exists():
        path.mkdir(parents=True)
        git("init", "--quiet")
        git("remote", "add", "origin", url)
    require((path / ".git").is_dir() and git("remote", "get-url", "origin") == url, f"Unexpected checkout: {path}")
    if subprocess.run(["git", "-C", str(path), "rev-parse", "--verify", "--quiet", "HEAD"],
                      stdout=subprocess.DEVNULL).returncode:
        require(not git("status", "--porcelain"), f"Nonempty checkout: {path}")
        git("fetch", "--depth=1", "--no-tags", "origin", sha)
        git("-c", "core.autocrlf=false", "checkout", "--detach", sha)
    require(git("rev-parse", "HEAD") == sha and not git("status", "--porcelain"), f"Wrong or modified checkout: {path}")
    print(f"verified {item['path']} {sha}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tree", type=Path, help="Upstream recursive GitHub tree JSON")
    parser.add_argument("--archives", type=Path, help="Directory of six original source archives")
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--restore", type=Path, help="Separate empty destination outside this repository")
    parser.add_argument("--all-plugins", action="store_true")
    parser.add_argument("--rebuilt", type=Path, help="Require 31 independently reconstructed ARM64 .so files")
    parser.add_argument("--llvm", type=Path, help="NDK r28 host prebuilt directory")
    parser.add_argument("--jna", type=Path, help="JNA 5.18.1 Android AAR")
    args = parser.parse_args()
    if args.jna and not args.llvm:
        parser.error("--jna needs --llvm")

    config = configparser.ConfigParser()
    config.read(ROOT / ".gitmodules", encoding="utf-8")
    modules = LOCK["modules"]
    declared = {config[k]["path"]: config[k]["url"] for k in config.sections()}
    require(len(modules) == len(declared) == 19 and declared == {m["path"]: m["url"] for m in modules},
            "Module inventory mismatch")
    pins = {m["path"]: m["commit"] for m in modules}
    require(all(re.fullmatch("[a-f0-9]{40}", sha) for sha in pins.values()), "Invalid gitlink")
    if args.tree:
        t = json.loads(args.tree.read_text(encoding="utf-8-sig"))
        require(not t.get("truncated") and t["url"] == LOCK["baseline"] and t["sha"] == t["url"].split("/")[-1],
                "Unexpected upstream tree")
        require(pins == {x["path"]: x["sha"] for x in t["tree"] if x["mode"] == "160000"}, "Upstream mismatch")
    print("19 upstream baseline gitlinks verified against " + ("tree and .gitmodules" if args.tree else ".gitmodules paths/URLs only"))

    verify_jni_inputs("sources", ROOT / "app/src/main/cpp")
    expected = LOCK["arm64"]
    require(len(expected) == 31, "Unexpected ARM64 inventory")
    inputs = {}
    for source in ("app/src/main", "tools/full-voice"):
        for path in (ROOT / source / "jniLibs" / ABI).glob("*.so"):
            require(path.name not in inputs, f"Duplicate library {path.name}")
            inputs[path.name] = path
    verify_files(inputs, expected, "checkout")
    if args.llvm:
        strip = args.llvm / "bin" / ("llvm-strip.exe" if (args.llvm / "bin/llvm-strip.exe").exists() else "llvm-strip")
        verify_jni_symbols(strip.with_name("llvm-nm" + strip.suffix), inputs)
        with tempfile.TemporaryDirectory() as tmp:
            artifacts = {"libc++_shared.so": args.llvm / "sysroot/usr/lib/aarch64-linux-android/libc++_shared.so"}
            if args.jna:
                with zipfile.ZipFile(args.jna) as aar:
                    artifacts["libjnidispatch.so"] = Path(aar.extract(f"jni/{ABI}/libjnidispatch.so", tmp))
            for name, source in artifacts.items():
                subprocess.run([strip, "--strip-unneeded", "-o", Path(tmp) / name, source], check=True)
            verify_files({n: Path(tmp) / n for n in artifacts}, {n: expected[n] for n in artifacts}, "NDK strip")
    if args.apk:
        with zipfile.ZipFile(args.apk) as apk:
            names = [n for n in apk.namelist() if n.startswith("lib/") and n.endswith(".so")]
            require(sorted(names) == sorted(f"lib/{ABI}/{n}" for n in expected), "APK library inventory mismatch")
            for name in names:
                with apk.open(name) as src:
                    require(digest(src) == expected[Path(name).name], f"APK SHA256 mismatch: {name}")
        print(f"APK: {len(expected)} SHA256 matches")
    if args.archives:
        a = LOCK["archives"]
        verify_files({n: args.archives / n for n in a}, {n: v["sha256"] for n, v in a.items()}, "archives")
    if args.rebuilt:
        verify_files({p.name: p for p in args.rebuilt.glob("*.so")}, expected, "rebuilt")
    if args.restore:
        require(not args.restore.resolve().is_relative_to(ROOT), "Restore outside repository")
        for item in modules:
            if item["path"].startswith("lib/") or args.all_plugins:
                restore(args.restore, item)
        restore(args.restore, dict(path="kenlm", url="https://github.com/kpu/kenlm.git",
                                   commit=LOCK["archives"]["kenlm.tar.gz"]["commit"]))


if __name__ == "__main__":
    main()
