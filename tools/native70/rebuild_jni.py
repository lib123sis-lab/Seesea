"""Rebuild only the ARM64 app JNI bridge with a prepared local native SDK."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

from audit import ABI, LOCK, ROOT, digest, require, verify_jni_inputs

NAME = "libnative-lib.so"
MAIN = ROOT / "app/src/main"
CPP = MAIN / "cpp"
LIB = MAIN / "jniLibs" / ABI


def rebuild(llvm, core, integration, work):
    env = dict(os.environ, TMP=str(work), TEMP=str(work), TMPDIR=str(work))

    def run(tool, *args):
        exe = llvm / "bin" / (tool + (".exe" if os.name == "nt" else ""))
        subprocess.run([exe, *args], check=True, cwd=work, env=env)

    flags = ["--target=aarch64-none-linux-android23", f"--sysroot={llvm / 'sysroot'}",
             "-Wall", "-Wextra", "-g", "-DANDROID", "-fdata-sections", "-ffunction-sections",
             "-funwind-tables", "-fstack-protector-strong", "-no-canonical-prefixes",
             "-D_FORTIFY_SOURCE=2", "-Wformat", "-Werror=format-security", "-O3", "-DNDEBUG"]
    fcitx = core / "android-prefix/usr/include/Fcitx5"
    module = fcitx / "Module/fcitx-module"
    uv = core / "prebuilt/libuv" / ABI
    boost = core / "prebuilt/boost" / ABI
    headers = integration / "headers"
    pinyin = integration / "addons/im/pinyin"

    def compile_cpp(source, options, system):
        includes = [arg for path in system for arg in ("-isystem", path)]
        obj = source.name + ".o"
        # Fcitx log macros trim __FILE__ on "/" only. Keep host paths out of .rodata.
        run("clang++", *options, *includes, *flags, "-std=c++20", "-fPIC", "-fvisibility=hidden",
            "-fvisibility-inlines-hidden", "-o", obj, "-c", source.as_posix())
        return obj

    defines = ["-DBOOST_IOSTREAMS_NO_LIB", "-DBOOST_IOSTREAMS_STATIC_LINK", "-DBOOST_RANDOM_NO_LIB",
               "-DBOOST_RANDOM_STATIC_LINK", "-Dnative_lib_EXPORTS", "-I", module / "unicode",
               "-I", module / "clipboard", "-I", pinyin]
    system = [uv / "include", fcitx / "Utils", fcitx / "Config", fcitx / "Core", boost / "include", headers]
    bridge = compile_cpp(CPP / "native-lib.cpp", defines, system)
    loader = compile_cpp(CPP / "androidaddonloader/androidaddonloader.cpp", defines, system)
    phrase = compile_cpp(pinyin / "customphrase.cpp", [], [fcitx / "Utils", headers, boost / "include"])
    archive = "libpinyin-customphrase.a"
    run("llvm-ar", "rcs", archive, phrase)
    # Match the Release target in app/src/main/cpp/CMakeLists.txt, including its link order.
    run("clang++", "-fPIC", *flags, "-Wl,--no-undefined", "-Wl,--as-needed", "-Wl,--no-rosegment",
        "-Wl,--no-undefined-version", "-Wl,--fatal-warnings", "-Wl,--gc-sections",
        "-Wl,--hash-style=gnu,--build-id=none", "-shared", f"-Wl,-soname,{NAME}", "-o", "raw.so",
        bridge, loader, "-llog", "-ldl", uv / "lib/libuv.a", LIB / "libFcitx5Core.so",
        boost / "lib/libboost_iostreams.a", LIB / "libIMEPinyin.so", LIB / "libIMETable.so",
        archive, "-ldl", LIB / "libFcitx5Config.so", boost / "lib/libboost_random.a",
        LIB / "libIMECore.so", LIB / "libFcitx5Utils.so", "-latomic", "-lm")
    run("llvm-strip", "--strip-unneeded", "-o", NAME, "raw.so")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--llvm", required=True, type=Path, help="NDK 28.0.13004108 host prebuilt directory")
    parser.add_argument("--core", required=True, type=Path, help="C2 root with android-prefix and prebuilt")
    parser.add_argument("--integration", required=True, type=Path, help="Root with headers and addons/im/pinyin")
    parser.add_argument("--out", required=True, type=Path, help="New output file outside the repository")
    args = parser.parse_args()
    out = args.out.resolve()
    require(not out.is_relative_to(ROOT) and not out.exists(), "Use a new output file outside this repository")
    revision = f"Pkg.Revision = {LOCK['jni']['ndk']}"
    require(revision in (args.llvm.resolve().parents[3] / "source.properties").read_text().splitlines(),
            f"Expected NDK {LOCK['jni']['ndk']}")
    verify_jni_inputs("sources", CPP)
    verify_jni_inputs("core", args.core)
    verify_jni_inputs("integration", args.integration)
    out.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
        rebuild(args.llvm.resolve(), args.core.resolve(), args.integration.resolve(), Path(tmp))
        with (Path(tmp) / NAME).open("rb") as lib:
            sha = digest(lib)
            require(sha == LOCK["arm64"][NAME], f"Unexpected JNI SHA256: {sha}")
            lib.seek(0)
            with out.open("xb") as dest:
                shutil.copyfileobj(lib, dest)
    print(f"{sha}  {out}")


if __name__ == "__main__":
    main()
