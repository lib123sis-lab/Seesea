#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Build the optional offline correction pack (rules + neural model).

The pack is a single archive so users download the feature once instead of
managing two independent models. Layout inside the zip:

    rules/same_pinyin.tsv
    rules/same_stroke.tsv
    rules/zh-bigram.bin
    rules/vocab.bin
    neural/model_int8.onnx
    neural/vocab.txt
    neural/config.json

The app extracts it to files/correction/{rules,neural}/. Neural files are taken
from the already published voice-csc-v1.zip; rules come from the repository
assets.

Usage:
    python tools/correction/build_offline_pack.py
    python tools/correction/build_offline_pack.py --neural-zip path/to/voice-csc-v1.zip
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app" / "src" / "main" / "assets"
DEFAULT_NEURAL_ZIP = ROOT.parent / "voice-packs" / "voice-csc-v1.zip"
VERSION = "v1"
RELEASE_TAG = "correction-v1"
ARCHIVE_NAME = "correction-v1.zip"
RELEASE_BASE = (
    "https://github.com/lib123sis-lab/penguin-lexicon-resources/"
    f"releases/download/{RELEASE_TAG}/"
)
CATALOGUE_ASSET = ASSETS / "corrector" / "offline-pack-catalogue.json"

RULES_FILES = [
    ("rules/same_pinyin.tsv", ASSETS / "corrector" / "same_pinyin.tsv"),
    ("rules/same_stroke.tsv", ASSETS / "corrector" / "same_stroke.tsv"),
    ("rules/zh-bigram.bin", ASSETS / "langmodel" / "zh-bigram.bin"),
    ("rules/vocab.bin", ASSETS / "langmodel" / "vocab.bin"),
]

NEURAL_FILES = [
    ("neural/model_int8.onnx", "voice-csc-v1/model_int8.onnx"),
    ("neural/vocab.txt", "voice-csc-v1/vocab.txt"),
    ("neural/config.json", "voice-csc-v1/config.json"),
]

README = """# 中文离线纠错包 v1（correction-v1）

本包是输入法「自动纠错」的可选离线数据，一次下载同时满足规则纠错与神经纠错：

- `rules/`：同音/形近混淆表 + 量化中文 bigram，安装到 `files/correction/rules/`
- `neural/`：MacBERT4CSC int8 ONNX 模型，安装到 `files/correction/neural/`

不安装本包时，输入法继续使用内置标点规则与内置回退数据，不会中断输入。

## 文件

| 路径 | 含义 |
| --- | --- |
| `rules/same_pinyin.tsv` | 同音字对（pycorrector confusion 数据，Apache-2.0） |
| `rules/same_stroke.tsv` | 形近字对（pycorrector confusion 数据，Apache-2.0） |
| `rules/zh-bigram.bin` | 量化中文 bigram 模型（Wikipedia 语料训练） |
| `rules/vocab.bin` | bigram 词表哈希索引 |
| `neural/model_int8.onnx` | MacBERT4CSC int8 ONNX 模型（~98.4 MiB） |
| `neural/vocab.txt` | MacBERT4CSC 词表 |
| `neural/config.json` | MacBERT4CSC 导出配置 |

## 来源与许可

- 混淆表：https://github.com/shibing624/pycorrector （Apache License 2.0）。
- bigram 模型：基于 AI-ModelScope/wikipedia-cn-20230720-filtered（CC BY-SA 4.0）
  训练并量化；再分发请保留署名与 `LICENSES/CC-BY-SA-4.0.txt`。
- 神经模型：shibing624/macbert4csc-base-chinese（Apache License 2.0），
  Xenova ONNX int8 导出；再分发请保留 `LICENSES/Apache-2.0.txt` 与
  `LICENSES/MacBERT4CSC-NOTICE.txt`。
- 生成脚本见仓库 `tools/langmodel/train_bigram.py`、
  `tools/corrector/build_confusion.py` 与 `tools/correction/build_offline_pack.py`。

## 校验

`SHA256SUMS` 列出全部数据文件；应用安装前会逐文件核对字节数与 SHA-256，
并校验整包 SHA-256。
"""


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def write_entry(archive: zipfile.ZipFile, name: str, data: bytes) -> None:
    info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
    info.compress_type = zipfile.ZIP_DEFLATED
    info.external_attr = 0o644 << 16
    archive.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)


def neural_payload(neural_zip: Path) -> dict[str, bytes]:
    if not neural_zip.is_file():
        raise SystemExit(f"missing neural pack: {neural_zip}")
    payload: dict[str, bytes] = {}
    with zipfile.ZipFile(neural_zip) as archive:
        for _, source_name in NEURAL_FILES:
            try:
                payload[source_name] = archive.read(source_name)
            except KeyError as error:
                raise SystemExit(f"missing entry {source_name} in {neural_zip}") from error
    return payload


def build(output_dir: Path, neural_zip: Path, catalogue_asset: Path | None) -> dict:
    output_dir.mkdir(parents=True, exist_ok=True)
    archive_path = output_dir / ARCHIVE_NAME
    neural = neural_payload(neural_zip)

    specs = []
    data: list[tuple[str, bytes]] = []
    for relative, path in RULES_FILES:
        if not path.is_file():
            raise SystemExit(f"missing required asset: {path}")
        blob = path.read_bytes()
        data.append((relative, blob))
        specs.append({"name": relative, "bytes": len(blob), "sha256": sha256_bytes(blob)})
    for relative, source_name in NEURAL_FILES:
        blob = neural[source_name]
        data.append((relative, blob))
        specs.append({"name": relative, "bytes": len(blob), "sha256": sha256_bytes(blob)})

    licence_dir = ASSETS / "licenses"
    apache = (licence_dir / "APACHE-2.0.txt").read_bytes()
    macbert = (licence_dir / "MacBERT4CSC-NOTICE.txt").read_bytes()
    checksums = "\n".join(f"{spec['sha256']}  {spec['name']}" for spec in specs) + "\n"

    with zipfile.ZipFile(archive_path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for relative, blob in data:
            write_entry(archive, relative, blob)
        write_entry(archive, "README.md", README.encode("utf-8"))
        write_entry(archive, "NOTICE.md", macbert)
        write_entry(archive, "LICENSES/Apache-2.0.txt", apache)
        write_entry(archive, "LICENSES/CC-BY-SA-4.0.txt", CC_BY_SA.encode("utf-8"))
        write_entry(archive, "LICENSES/MacBERT4CSC-NOTICE.txt", macbert)
        write_entry(archive, "SHA256SUMS", checksums.encode("utf-8"))

    with zipfile.ZipFile(archive_path) as archive:
        if archive.testzip() is not None:
            raise SystemExit("zip integrity check failed")
        for spec in specs:
            blob = archive.read(spec["name"])
            if len(blob) != spec["bytes"] or sha256_bytes(blob) != spec["sha256"]:
                raise SystemExit(f"zip entry changed during packaging: {spec['name']}")

    archive_size = archive_path.stat().st_size
    archive_sha = sha256_file(archive_path)
    catalogue = {
        "version": 1,
        "id": "correction-v1",
        "name": "中文离线纠错包",
        "archive": {
            "url": RELEASE_BASE + ARCHIVE_NAME,
            "bytes": archive_size,
            "sha256": archive_sha,
            "sources": [
                "https://ghfast.top/" + RELEASE_BASE + ARCHIVE_NAME,
                "https://gh-proxy.com/" + RELEASE_BASE + ARCHIVE_NAME,
                RELEASE_BASE + ARCHIVE_NAME,
            ],
        },
        "files": specs,
    }
    encoded = json.dumps(catalogue, ensure_ascii=False, indent=2) + "\n"
    (output_dir / "catalogue.json").write_text(encoded, encoding="utf-8")
    if catalogue_asset is not None:
        catalogue_asset.parent.mkdir(parents=True, exist_ok=True)
        catalogue_asset.write_text(encoded, encoding="utf-8")
    (output_dir / "SHA256SUMS").write_text(
        "\n".join(
            [f"{archive_sha}  {ARCHIVE_NAME}"]
            + [f"{spec['sha256']}  {spec['name']}" for spec in specs]
        )
        + "\n",
        encoding="utf-8",
    )
    print(f"archive:   {archive_path}")
    print(f"bytes:     {archive_size}")
    print(f"sha256:    {archive_sha}")
    print(f"catalogue: {output_dir / 'catalogue.json'}")
    if catalogue_asset is not None:
        print(f"asset:     {catalogue_asset}")
    print("files:")
    for spec in specs:
        print(f"  {spec['name']}  {spec['bytes']}  {spec['sha256']}")
    return catalogue


CC_BY_SA = """Creative Commons Attribution-ShareAlike 4.0 International

本数据包中的 bigram 模型由中文维基百科语料（CC BY-SA 4.0）训练而来。
许可全文：https://creativecommons.org/licenses/by-sa/4.0/legalcode

署名：Wikipedia contributors, via AI-ModelScope/wikipedia-cn-20230720-filtered。
"""


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=ROOT.parent / "correction-pack",
        help="output directory (default: work/correction-pack next to the repo)",
    )
    parser.add_argument(
        "--neural-zip",
        type=Path,
        default=DEFAULT_NEURAL_ZIP,
        help="voice-csc-v1.zip containing the MacBERT4CSC files",
    )
    parser.add_argument(
        "--catalogue-asset",
        type=Path,
        default=CATALOGUE_ASSET,
        help="where to write the app asset catalogue (empty string to skip)",
    )
    args = parser.parse_args()
    asset = args.catalogue_asset if str(args.catalogue_asset) else None
    build(args.output_dir.resolve(), args.neural_zip.resolve(), asset)
    return 0


if __name__ == "__main__":
    sys.exit(main())
