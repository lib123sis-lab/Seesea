#!/usr/bin/env bash
# Fetch the MacBERT4CSC ONNX int8 pack used by the experimental 自动纠错 feature.
#
# Upstream: shibing624/macbert4csc-base-chinese (Apache-2.0), ONNX int8 conversion by
# Xenova/macbert4csc-base-chinese.  The model is downloaded through hf-mirror.com, four
# HTTP ranges in parallel, and every file is verified by byte size and sha256.
#
# Usage: tools/corrector/fetch_csc_pack.sh [OUT_DIR]
#        (default OUT_DIR: ../../work/csc-pack/download relative to this script)
set -euo pipefail

REPO="Xenova/macbert4csc-base-chinese"
BASE="https://hf-mirror.com/${REPO}/resolve/main"
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="${1:-$HERE/../../work/csc-pack/download}"
mkdir -p "$OUT"

MODEL="model_int8.onnx"
MODEL_BYTES=103126077
MODEL_SHA="11fd06011b1381bcb2f5ac1cd9c208d502ce652876c79c2903bcd786e0bfb97b"
PARTS=4

fetch_small() {
  local remote="$1" local_name="$2" bytes="$3" sha="$4"
  local target="$OUT/$local_name"
  if [[ -f "$target" && "$(wc -c < "$target")" == "$bytes" ]]; then
    echo "reuse  $local_name"
  else
    for attempt in $(seq 1 10); do
      echo "fetch  $local_name (attempt $attempt)"
      rm -f "$target.part"
      if curl -fL -A "Mozilla/5.0" --connect-timeout 20 --speed-limit 10240 --speed-time 30 \
           --max-time 600 -o "$target.part" "$BASE/$remote"; then
        mv "$target.part" "$target"
        break
      fi
      sleep 2
    done
  fi
  local actual
  actual=$(wc -c < "$target")
  [[ "$actual" == "$bytes" ]] || { echo "size mismatch $local_name: $actual != $bytes" >&2; exit 1; }
  echo "$sha  $target" >> "$OUT/SHA256SUMS.txt.part"
}

fetch_model() {
  local target="$OUT/$MODEL"
  if [[ -f "$target" && "$(wc -c < "$target")" == "$MODEL_BYTES" ]]; then
    echo "reuse  $MODEL"
    return
  fi
  local chunk=$(( (MODEL_BYTES + PARTS - 1) / PARTS ))
  local pids=()
  for i in $(seq 0 $((PARTS - 1))); do
    local start=$(( i * chunk ))
    local end=$(( start + chunk - 1 ))
    (( end >= MODEL_BYTES )) && end=$(( MODEL_BYTES - 1 ))
    (
      local part="$OUT/$MODEL.part$i"
      local want=$(( end - start + 1 ))
      for attempt in $(seq 1 12); do
        local have=0
        [[ -f "$part" ]] && have=$(wc -c < "$part")
        (( have == want )) && exit 0
        (( have > want )) && { rm -f "$part"; have=0; }
        local from=$(( start + have ))
        curl -fL -A "Mozilla/5.0" --connect-timeout 20 --speed-limit 20480 --speed-time 30 \
             --max-time 900 -r "$from-$end" "$BASE/$MODEL" >> "$part" || sleep 2
      done
      local have
      have=$(wc -c < "$part")
      (( have == want )) || { echo "part $i incomplete: $have/$want" >&2; exit 1; }
    ) &
    pids+=($!)
  done
  local failed=0
  for pid in "${pids[@]}"; do wait "$pid" || failed=1; done
  (( failed == 0 )) || { echo "one or more parts failed" >&2; exit 1; }
  cat "$OUT/$MODEL.part"0 "$OUT/$MODEL.part"1 "$OUT/$MODEL.part"2 "$OUT/$MODEL.part"3 > "$target"
  rm -f "$OUT/$MODEL.part"*
  local actual
  actual=$(wc -c < "$target")
  [[ "$actual" == "$MODEL_BYTES" ]] || { echo "model size mismatch: $actual" >&2; exit 1; }
  echo "$MODEL_SHA  $target" >> "$OUT/SHA256SUMS.txt.part"
}

: > "$OUT/SHA256SUMS.txt.part"
fetch_small "vocab.txt" "vocab.txt" 109540 "45bbac6b341c319adc98a532532882e91a9cefc0329aa57bac9ae761c27b291c"
fetch_small "config.json" "config.json" 845 "c791c7fa4a90bbcd352bed7fd3ce4049457529c9f56fab4fcee2a4115316dff9"
fetch_model

cd "$OUT"
awk '{print $1"  "$2}' SHA256SUMS.txt.part > SHA256SUMS.txt
rm -f SHA256SUMS.txt.part
sha256sum -c SHA256SUMS.txt
echo "pack files ready in $OUT"
