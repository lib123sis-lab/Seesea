#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-2.1-or-later
set -euo pipefail
repo=$(realpath "$1")
out=$(realpath "$2")
cache=$(realpath "$3")
cd "$repo"
export LC_ALL=C.UTF-8
export GIT_DIR=$(wslpath -u "$(sed -n 's/^gitdir: //p' .git | tr -d '\r')")
export GIT_WORK_TREE="$repo"
export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=safe.directory GIT_CONFIG_VALUE_0="$repo"
for package in libime-bin libimecore0 libimepinyin0; do
    test "$(dpkg-query -W -f='${Version}' "$package")" = '1.1.5-1'
done
test -x "$out/download-probe"
test ! -e "$out/downloads" || { printf 'Output exists; choose a fresh directory.\n' >&2; exit 2; }
mkdir -p "$out/downloads/files"
python3 - "$cache" "$out/downloads/files" <<'PY'
import hashlib,json,shutil,sys
from pathlib import Path
for p in json.loads(Path('data/lexicon/downloads/pinned-sources.json').read_text())['resources']:
    source=Path(sys.argv[1])/p['filename']
    assert source.stat().st_size==p['bytes']
    assert hashlib.sha256(source.read_bytes()).hexdigest()==p['sha256'], p['id']
    shutil.copyfile(source,Path(sys.argv[2])/p['filename'])
    print('Verified cached dictionary',p['id'],p['bytes'],flush=True)
PY
python3 tools/lexicon/audit_downloaded_dictionaries.py --sources data/lexicon/downloads/pinned-sources.json --catalogue app/src/main/assets/dictionaries/downloads/manifest.json --probe "$out/download-probe" --assets app/src/main/assets --directory "$out/downloads/files" --output "$out/downloads/report.json"
python3 - "$out/downloads/report.json" <<'PY'
import json,sys
from pathlib import Path
report=json.loads(Path(sys.argv[1]).read_text())
known={('jxs','继续说'):(14,None),('mc','没错'):(11,None),('ysjzs','有时间再说'):(11,12)}
for field in ('dailyRegressions','catalogueRegressions'):
    for row in report[field]:
        old=known.get((row['input'],row['target']))
        assert old is not None and row['before']==old[0] and (old[1] is None or (row['after'] is not None and row['after']<=old[1])), (field,row)
    print(field,len(report[field]),'existing regressions; no new/worse cases')
PY
python3 tools/lexicon/focused_download_dictionary_diagnostic.py --probe "$out/download-probe" --assets app/src/main/assets --directory "$out/downloads/files" --catalogue app/src/main/assets/dictionaries/downloads/manifest.json --output "$out/downloads/focused-candidates.json"
python3 tools/lexicon/trace_dictionary_search.py --probe "$out/search-probe" --assets app/src/main/assets --directory "$out/downloads/files" --catalogue app/src/main/assets/dictionaries/downloads/manifest.json --output "$out/downloads/search-trace.json"
