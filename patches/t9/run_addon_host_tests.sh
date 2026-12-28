#!/usr/bin/env bash
set -euo pipefail
ulimit -c 0
stage=/root/t9-native-20261022
base=/root/c2-native-pinned-20261021
windows="${FCITX_TEST_WORKSPACE:-$(cd "$(dirname "$0")/../../.." && pwd)}"
repo="$(cd "$(dirname "$0")/../.." && pwd)"
assets="${FCITX_TEST_ASSETS:-$repo/app/src/main/assets}"
mkdir -p "$stage/addons"
cp -a "$windows/t9-native-source-20261022/addons/." "$stage/addons/"
cmake -S "$stage/addons" -B "$stage/build-addons" -DCMAKE_PREFIX_PATH="$stage/prefix;$base/prefix" -DENABLE_TEST=OFF -DENABLE_GUI=OFF -DENABLE_BROWSER=OFF -DENABLE_CLOUDPINYIN=OFF -DENABLE_DATA=OFF -DENABLE_OPENCC=OFF -DFCITX_ANDROID_C2_SOURCE_DIR="$repo/app/src/main/cpp"
cmake --build "$stage/build-addons" --target pinyin -j2
export LD_LIBRARY_PATH="${FCITX_TEST_LIBRARY_PATH:-$stage/prefix/lib}:$base/prefix/lib"
g++ -std=c++20 -Wall -Wextra -Werror -I"$repo/app/src/main/cpp" -I"$stage/addons/im/pinyin" -I"$stage/prefix/include/LibIME" -I"$base/prefix/include/Fcitx5/Core" -I"$base/prefix/include/Fcitx5/Config" -I"$base/prefix/include/Fcitx5/Utils" "$repo/tests/native/nine_key_addon.cpp" -L"$stage/prefix/lib" -L"$base/prefix/lib" -Wl,-rpath,"$stage/prefix/lib:$base/prefix/lib" -lFcitx5Core -lFcitx5Config -lFcitx5Utils -lIMEPinyin -lIMECore -ldl -o "$stage/nine-key-addon-test"
stdbuf -oL "$stage/nine-key-addon-test" "$base" "$assets" "$stage/addons" "$stage/build-addons" "$@"
