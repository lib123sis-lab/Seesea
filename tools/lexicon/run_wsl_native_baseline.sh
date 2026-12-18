#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-2.1-or-later
# Local reproduction of the pinned native-daily CI; no Android library replacement.
set -euo pipefail
repo=$(realpath "$1")
out=$(realpath -m "$2")
test -f "$repo/tools/lexicon/candidate_probe_v056.cpp"
test ! -e "$out" || { printf 'Output already exists; choose a new checkpoint: %s\n' "$out" >&2; exit 2; }
mkdir -p "$out/games"
cd "$repo"
export LC_ALL=C.UTF-8
if test -f .git; then
    task_gitdir=$(sed -n 's/^gitdir: //p' .git | tr -d '\r')
    if [[ "$task_gitdir" =~ ^[A-Za-z]:/ ]]; then
        export GIT_DIR=$(wslpath -u "$task_gitdir")
        export GIT_WORK_TREE="$repo"
    fi
fi
export GIT_CONFIG_COUNT=1
export GIT_CONFIG_KEY_0=safe.directory
export GIT_CONFIG_VALUE_0="$repo"
git rev-parse HEAD > "$out/source-commit.txt"
dpkg-query -W libime-bin libimecore0 libimepinyin0 libfcitx5utils2 > "$out/host-packages.txt"
test "$(dpkg-query -W -f='${Version}' libime-bin)" = '1.1.5-1'
test "$(dpkg-query -W -f='${Version}' libimecore0)" = '1.1.5-1'
test "$(dpkg-query -W -f='${Version}' libimepinyin0)" = '1.1.5-1'
uname -a > "$out/kernel.txt"
g++ -std=c++17 -I/usr/include/LibIME -I/usr/include/Fcitx5/Utils tools/lexicon/candidate_probe_v056.cpp -o "$out/candidate-probe" -lIMEPinyin -lIMECore -lFcitx5Utils
g++ -std=c++17 -I/usr/include/LibIME -I/usr/include/Fcitx5/Utils tools/lexicon/download_dictionary_probe.cpp -o "$out/download-probe" -lIMEPinyin -lIMECore -lFcitx5Utils
g++ -std=c++17 -I/usr/include/LibIME -I/usr/include/Fcitx5/Utils tools/lexicon/dictionary_search_trace.cpp -o "$out/search-probe" -lIMEPinyin -lIMECore -lFcitx5Utils
python3 tools/lexicon/tests/test_daily_regression_reporting.py
libime_pinyindict data/lexicon/v057/daily-corrected.txt "$out/daily-corrected.dict"
cmp "$out/daily-corrected.dict" app/src/main/assets/usr/share/fcitx5/pinyin/dictionaries/daily-cn.dict
libime_pinyindict -d "$out/daily-corrected.dict" "$out/daily-roundtrip.txt"
PYTHONPATH=tools/lexicon python3 - "$out/daily-roundtrip.txt" <<'PY'
from dictionaries import verify_roundtrip
from pathlib import Path
import sys
verify_roundtrip(Path('data/lexicon/v057/daily-corrected.txt').read_text(), Path(sys.argv[1]).read_text())
PY
python3 tools/lexicon/run_daily_regression.py --probe "$out/candidate-probe" --assets app/src/main/assets --before data/lexicon/v057/daily-before.dict --after "$out/daily-corrected.dict" --fixture data/lexicon/v057/daily-regression.json --output "$out/daily-ranks.json"
python3 - "$out/daily-ranks.json" <<'PY'
import json, sys
from pathlib import Path
r=json.loads(Path(sys.argv[1]).read_text())
assert r['beforeMetrics']['inputs']==197
assert r['afterMetrics']['targetFirstCount']>=r['beforeMetrics']['targetFirstCount']
for c in r['rankChanges']:
    assert c['after'] is not None and (c['before'] is None or c['after']<=c['before']), c
PY
for name in roco-world pns; do
    libime_pinyindict "data/lexicon/games/$name.txt" "$out/games/$name.dict"
    cmp "$out/games/$name.dict" "app/src/main/assets/dictionaries/game-packs/$name.dict"
    libime_pinyindict -d "$out/games/$name.dict" "$out/games/$name.roundtrip.txt"
    PYTHONPATH=tools/lexicon python3 - "$name" "$out/games/$name.roundtrip.txt" <<'PY'
from dictionaries import verify_roundtrip
from pathlib import Path
import sys
verify_roundtrip(Path('data/lexicon/games/'+sys.argv[1]+'.txt').read_text(), Path(sys.argv[2]).read_text())
PY
done
python3 tools/lexicon/run_game_regression.py --probe "$out/candidate-probe" --assets app/src/main/assets --daily "$out/daily-corrected.dict" --games "$out/games" --output "$out/games/ranks.json"
sha256sum "$out/candidate-probe" "$out/download-probe" "$out/search-probe" "$out/daily-corrected.dict" > "$out/SHA256SUMS"
printf 'Local pinned native daily/game baseline finished. Downloaded-dictionary diagnostics are a separate step.\n'
