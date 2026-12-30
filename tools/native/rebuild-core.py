# SPDX-License-Identifier: LGPL-2.1-or-later
"""Replay the pinned ARM64 IMECore link in a new directory, changing only datrie.cpp.

Requires the recorded Release object cache, matching libime source and Android
dependencies. Use the full source build if the saved objects do not match.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess

HERE = Path(__file__).resolve().parent
BEFORE = '0f5b315c1af0304bd383ac4cc253c84f8cc36e15fb0e2435c595209aed20a3ab'
AFTER = '85c24ec08bf8d7529d7f39be5d76987eccbe01941dc5141d888f16406f6d51dc'
ORIGINAL_SOURCE = '8ce72295535164fcda9a277c6b5a31ba3395c5f6844270c20f756ad47ffabaac'
PATCHED_SOURCE = 'ece2442fb04d3fa94fa6b339bcc6fb88c92fafb9ac8ad84e7727233ed0ab9c7d'
PATCH = 'c36d0683fe6f1fb7e19e5eaff16507a9306212849dd3142b12c86a0983b83995'


def checked(path, expected):
    actual = hashlib.sha256(path.read_bytes()).hexdigest()
    if actual != expected:
        raise SystemExit(f'SHA-256 mismatch for {path}: expected {expected}, got {actual}')
    return path


def output(*args, cwd):
    return subprocess.check_output(args, cwd=cwd, text=True, encoding='utf-8')


def inspect(llvm, target):
    def read(*flags):
        return output(llvm / 'llvm-readelf.exe', '-W', *flags, target, cwd=target.parent).splitlines()
    symbols = []
    for row in read('--dyn-syms'):
        fields = row.split()
        if len(fields) >= 8 and fields[0][:-1].isdigit():
            symbols.append((*fields[3:6], fields[6] == 'UND', *fields[7:]))
    deps = [r.split('[')[1].split(']')[0] for r in read('-d') if '(NEEDED)' in r or '(SONAME)' in r]
    align = [int(r.split()[-1], 0) for r in read('-l') if r.strip().startswith('LOAD ')]
    if len(symbols) != 952 or not deps or not align or min(align) < 16384:
        raise SystemExit(f'Invalid ARM64 library metadata for {target}')
    return sorted(symbols), deps, align


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    arguments = {
        'llvm': 'Windows NDK 28.0.13004108 toolchains/llvm/prebuilt/windows-x86_64',
        'build': 'libime Android Release build tree containing libime/src/libime/core/CMakeFiles',
        'source': 'unmodified libime 1bae6919 root or working tree before patch 0004',
        'fcitx-include': 'directory containing fcitx-utils/macros.h',
        'fcitx-utils': 'locked ARM64 libFcitx5Utils.so',
        'prebuilt': 'prebuilt tree containing boost/arm64-v8a and zstd/arm64-v8a',
        'out': 'new output directory outside source and cached objects',
    }
    for key, help_text in arguments.items():
        parser.add_argument('--' + key, type=Path, required=True, help=help_text)
    parser.add_argument('--inputs', type=Path, default=HERE / 'relink-inputs.json')
    parser.add_argument('--patch', type=Path, default=HERE / 'patches/0004-datrie-lazy-io.patch')
    parser.add_argument('--git', default='git')
    opts = parser.parse_args()
    llvm = opts.llvm.resolve() / 'bin'
    src = opts.source.resolve() / 'src/libime/core'
    build = opts.build.resolve()
    fcitx = opts.fcitx_include.resolve()
    prebuilt = opts.prebuilt.resolve()
    boost = prebuilt / 'boost/arm64-v8a'
    zstd = prebuilt / 'zstd/arm64-v8a'
    out = opts.out.resolve()
    inputs = json.loads(opts.inputs.read_text(encoding='utf-8'))
    objects = [checked(build / name, digest) for name, digest in inputs.items() if name.endswith('.o')]
    if len(objects) != 50 or objects[39].name != 'dictionary.cpp.o':
        raise SystemExit('Expected 50 matching objects in the original link order')
    objects.insert(39, 'datrie.cpp.o')
    libs = [
        checked(opts.fcitx_utils.resolve(), '526c5ad044c8a1b254f49353f9965f3a1e91b107aa2a5d88aa9f03497b20669f'),
        checked(boost / 'lib/libboost_iostreams.a', inputs['libboost_iostreams.a']),
        checked(zstd / 'lib/libzstd.a', inputs['libzstd.a']),
        checked(boost / 'lib/libboost_random.a', inputs['libboost_random.a']),
    ]
    checked(src / 'utils_p.h', '7b9439193b4bfe2d26e296d86d04f30f59d85cf9d4de2c959d19ae61e46ad041')
    checked(src / 'datrie.h', '94454b8655e06332ccc927e667d63db8ad11fc96d180669f4711a67ff861e3ca')
    checked(src / 'naivevector.h', 'c232b7af93778c51586e7bb715341b97df3bc962e4c1dad8266812619053304f')
    checked(src / 'endian_p.h', '623be40be97fa09d8313d65f40ac291e0d9f893ebffb9b1d9fbf974dd1a3151a')
    checked(build / 'libime/src/libime/core/libimecore_export.h', '1bb8664b3f230b4789a55b6466d54d1b16e8a48b4a4670ccedb65f1bd8edba1d')
    checked(fcitx / 'fcitx-utils/macros.h', '821f713cbe4162522a50b54d0834e839e69c278cc6107a26267b3f55f61e6c21')
    original = checked(src / 'datrie.cpp', ORIGINAL_SOURCE).read_bytes()
    patch = opts.patch.read_bytes().replace(b'\r\n', b'\n')
    if hashlib.sha256(patch).hexdigest() != PATCH:
        raise SystemExit('Patch 0004 checksum mismatch')
    print('Verified 50 cached objects, 3 static archives, Fcitx5Utils, headers, input and patch', flush=True)
    out.mkdir(parents=True, exist_ok=False)
    os.environ['TEMP'] = os.environ['TMP'] = str(out)
    clang = llvm / 'clang++.exe'
    print(output(clang, '--version', cwd=out).splitlines()[0])
    common = [clang, '--target=aarch64-none-linux-android23', f'--sysroot={llvm.parent / "sysroot"}']
    flags = ('-Wall -Wextra -g -DANDROID -fdata-sections -ffunction-sections -funwind-tables '
             '-fstack-protector-strong -no-canonical-prefixes -D_FORTIFY_SOURCE=2 -Wformat '
             '-Werror=format-security -O3 -DNDEBUG').split()
    defines = ('-DBOOST_ALL_NO_EMBEDDED_GDB_SCRIPTS -DBOOST_IOSTREAMS_NO_LIB -DBOOST_IOSTREAMS_STATIC_LINK '
               '-DBOOST_RANDOM_NO_LIB -DBOOST_RANDOM_STATIC_LINK -DIMECore_EXPORTS -DKENLM_MAX_ORDER=3 '
               '-D_LIBCPP_ENABLE_CXX17_REMOVED_UNARY_BINARY_FUNCTION').split()
    includes = [f'-I{p}' for p in [build / 'libime', src.parent.parent, build / 'libime/src', src / 'kenlm', src]]
    for path in (fcitx, boost / 'include', zstd / 'include'):
        includes.extend(['-isystem', path])
    compile_args = [*common, *defines, *includes, *flags, '-std=c++20', '-fPIC', '-fvisibility=hidden',
                    '-fvisibility-inlines-hidden', '-o', 'datrie.cpp.o', '-c', 'src/libime/core/datrie.cpp']
    link_args = [*common, '-fPIC', *flags, '-Wl,--no-undefined', '-Wl,--as-needed', '-Wl,--no-rosegment',
                 '-Wl,--no-undefined-version', '-Wl,--fatal-warnings', '-Qunused-arguments', '-Wl,--gc-sections',
                 '-Wl,--hash-style=gnu', '-Wl,--build-id=none', '-shared', '-Wl,-soname,libIMECore.so',
                 '-o', 'unstripped.so', *objects, *libs, '-latomic', '-lm']
    metadata = []
    for mode, digest in [('before', BEFORE), ('candidate', AFTER)]:
        stage = out / mode
        file = stage / 'src/libime/core/datrie.cpp'
        file.parent.mkdir(parents=True)
        file.write_bytes(original)
        if mode == 'candidate':
            subprocess.run([opts.git, '-c', 'core.autocrlf=false', 'apply', '-'], input=patch, cwd=stage, check=True)
            checked(file, PATCHED_SOURCE)
        subprocess.run(compile_args, cwd=stage, check=True)
        subprocess.run(link_args, cwd=stage, check=True)
        target = stage / 'libIMECore.so'
        subprocess.run([llvm / 'llvm-strip.exe', '--strip-unneeded', '-o', target, 'unstripped.so'], cwd=stage, check=True)
        checked(target, digest)
        print(f'{mode}: {target} {target.stat().st_size} bytes sha256={digest}', flush=True)
        metadata.append(inspect(llvm, target))
    if metadata[0] != metadata[1]:
        raise SystemExit('Dynamic symbols, dependencies, SONAME or segment alignment changed')
    print('PASS: both hashes verified. 952 dynamic symbols, SONAME, dependencies and LOAD alignment unchanged.')


if __name__ == '__main__':
    main()
