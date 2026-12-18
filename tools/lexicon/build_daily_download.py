#!/usr/bin/env python3
"""Package an external daily dictionary, optionally including frequency policy.

Inputs remain in source for native regression; Gradle omits them from APK assets.
Pass converter-exported text to include corresponding dictionary sources in ZIP.
"""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[2]

def build(sources, output, pack="daily", native_dir=None, version=1, frequency_policy=None):
    assets = ROOT / "app/src/main/assets"
    files = {}
    metadata = {"name": "日常词库" if pack == "daily" else "雾凇拼音（历史补充包）", "version": version,
        "changes": "distribution only; words and native scores unchanged", "dictionaries": []}
    for name in (("daily-cn",) if pack == "daily" else ("modern-cn",)):
        binary = (native_dir or assets / "usr/share/fcitx5/pinyin/dictionaries") / f"{name}.dict"
        text = sources / f"{name}.txt"
        raw = binary.read_bytes()
        if raw.startswith(b"version https://git-lfs"):
            raise ValueError("Download native dictionary LFS contents first")
        files[name + ".dict"] = raw
        files["source/" + name + ".txt"] = text.read_bytes()
        metadata["dictionaries"].append({"id": name, "entries": len(text.read_text(encoding="utf-8").splitlines()),
            "bytes": len(raw), "sha256": hashlib.sha256(raw).hexdigest()})
    files["LICENSE-GPL-3.0.txt"] = (assets / "dictionaries/LICENSE-GPL-3.0.txt").read_bytes()
    if frequency_policy is not None:
        policy = json.loads(frequency_policy.read_text(encoding="utf-8"))
        metadata["changes"] = "bounded upstream-frequency prior for matched phrases of four or more characters"
        metadata["frequencyPolicy"] = "frequency-policy.json"
        metadata["adjustedEntries"] = policy["adjusted"]
        files["frequency-policy.json"] = frequency_policy.read_bytes()
    files["SOURCES.md"] = (f"# {metadata['name']}来源\n\n"
        "Rime Ice / 雾凇拼音，iDvel and contributors：\n"
        "https://github.com/iDvel/rime-ice/tree/da1fbe602e38f26db846fa10120ee64c2b0324c0\n\n"
        + ("沿用现有词条；四字及以上的匹配短语采用上游调频权重的对数压缩先验；"
           "短词与未匹配词保持中性。对应源文件、固定修订、公式和逐条权重见frequency-policy.json。"
           "该权重不是用户使用统计，不承诺每个缩写都应首选同一个词。"
           if frequency_policy is not None else "沿用项目历史日常表达及网络表达补充；本轮不新增词条或更改原生分值，不宣称候选质量提升。")
        + "数据按GPL-3.0分发，许可全文随包提供。\n\n"
        "source/*.txt 为本包原生字典经 libime_pinyindict 导出的对应数据源，"
        "可使用 libime 1.1.12 的 libime_pinyindict source/名称.txt 名称.dict 重新构建。\n").encode()
    files["manifest.json"] = (json.dumps(metadata, ensure_ascii=False, indent=2) + "\n").encode()
    output.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(output, "w", ZIP_DEFLATED, compresslevel=6) as zip_file:
        for name, content in files.items():
            info = ZipInfo(name, date_time=(2026, 10, 23, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o100644 << 16
            zip_file.writestr(info, content)
    metadata["archiveBytes"] = output.stat().st_size
    metadata["archiveSha256"] = hashlib.sha256(output.read_bytes()).hexdigest()
    return metadata

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sources", type=Path, required=True)
    parser.add_argument("--pack", choices=("daily", "rime-ice"), default="daily")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--native-dir", type=Path)
    parser.add_argument("--version", type=int, default=1)
    parser.add_argument("--frequency-policy", type=Path)
    args = parser.parse_args()
    print(json.dumps(build(args.sources, args.output, args.pack, args.native_dir, args.version, args.frequency_policy), ensure_ascii=False, indent=2))
