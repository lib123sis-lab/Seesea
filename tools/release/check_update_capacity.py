#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Offline preflight for a complete GitHub draft, its signed plan and the last ten releases.

Use full REST objects, including every uploaded asset, not gh release view projections.
This checks size, shape and digests. The Android verifier checks the certificate and signature.
"""
from __future__ import annotations

import argparse
import base64
import copy
import hashlib
import json
import re
import sys
import time
from pathlib import Path

LEGACY = 256 * 1024
COMPACT = 16 * 1024
REPO = "https://github.com/lib123sis-lab/Seesea/releases/download/"
TAG = re.compile(r"v([0-9]{1,9}(?:\.[0-9]{1,9}){1,3})(?:-([1-9][0-9]{0,9}))?")
HASH = re.compile(r"[0-9a-f]{64}")


def encode(obj):
    return json.dumps(obj, separators=(",", ":"), ensure_ascii=False, allow_nan=False).encode("utf-8")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def projected(public, draft):
    """Promote the draft in memory. Never shrink the REST objects or count the old tag twice."""
    candidate = copy.deepcopy(draft)
    tag = candidate["tag_name"]
    require(TAG.fullmatch(tag), "Unexpected release tag")
    require(isinstance(public, list) and public, "Missing release history")
    old = [row for row in public if not row["draft"] and row["tag_name"] != tag]
    require(len(old) >= 9, "Provide at least nine other public releases")
    if candidate["draft"]:
        candidate["draft"] = False
        candidate["published_at"] = candidate.get("created_at") or "2000-01-01T00:00:00Z"
        for asset in candidate["assets"]:
            asset["browser_download_url"] = REPO + tag + "/" + asset["name"]
    return [candidate, *old[:9]]


def validate_plan(row, signed):
    require(0 < len(signed) <= LEGACY, f"Signed plan is {len(signed)} bytes (limit {LEGACY})")
    cert, signature, payload = signed.split(b"\n", 2)
    require(base64.b64decode(cert, validate=True) and base64.b64decode(signature, validate=True),
            "Missing signature header")
    plan = json.loads(payload)
    assets = {a["name"]: a for a in row["assets"]}
    require(len(assets) == len(row["assets"]), "Duplicate release asset")
    tag = row["tag_name"]
    version = TAG.fullmatch(tag)[1]

    def check(name, size, digest):
        asset = assets[name]
        require(HASH.fullmatch(digest) and 0 < size <= 2**31, "Bad asset length or digest")
        require(asset["state"] == "uploaded" and asset["size"] == size and
                asset["digest"] == "sha256:" + digest and
                asset["browser_download_url"] == REPO + tag + "/" + name, f"Incorrect asset {name}")
        return asset

    def chunks(item):
        require(len(item["hashes"]) == (item["size"] + 1048575) // 1048576 and
                all(HASH.fullmatch(h) for h in item["hashes"]), "Invalid chunk metadata")

    chunks(plan)
    require(sum(n.endswith(".apk") for n in assets) == 1, "Expected a single APK")
    apk = check(f"Seesea-{version}-arm64-v8a.apk", plan["size"], plan["target"])
    check(plan["target"] + ".plan", len(signed), hashlib.sha256(signed).hexdigest())
    deltas = plan.get("deltas", [])
    require(len(deltas) <= 8 and len(deltas) == sum(n.endswith(".delta") for n in assets),
            "Patch count mismatch")
    seen = set()
    for delta in deltas:
        chunks(delta)
        require(HASH.fullmatch(delta["base"]) and delta["base"] not in seen and
                delta["baseSize"] > 0 and delta["size"] < plan["size"], "Invalid patch metadata")
        seen.add(delta["base"])
        check(f"Seesea-{delta['base']}-{delta['sha']}.delta", delta["size"], delta["sha"])
    return apk


def announcement(row, apk, now):
    """Only the validated Android asset and in-app notes enter the new signed envelope."""
    tag = row["tag_name"]
    version, tagged_code = TAG.fullmatch(tag).groups()
    require(not row["draft"] and not row["prerelease"], "A preview cannot become latest.plan")
    body = row["body"].replace("\r\n", "\n")
    marker = re.search(r"(?m)^versionCode\s*[:=]\s*([0-9]+)\s*$", body)
    heading = re.search(r"(?m)^#{1,6}\s+" + re.escape(version) +
                        r"\s+更新\s*[（(]([0-9]+)[）)][ \t]*$", body)
    require(heading, "Missing update heading")
    code = heading[1]
    require(0 < int(code) < 2**31 and (not tagged_code or tagged_code == code) and
            (not marker or marker[1] == code), "Inconsistent update code")
    notes = re.split(r"(?m)^(?:#|---|AP[KP] SHA)", body[heading.end():], maxsplit=1)[0].strip()
    require(8 <= len(notes.encode("utf-16-le")) // 2 <= 600, "Incorrect in-app note length")
    release = dict(tag_name=tag, draft=False, prerelease=False,
                   body=f"### {version} 更新（{code}）\n{notes}",
                   assets=[{k: apk[k] for k in ("name", "size", "digest", "state", "browser_download_url")}])
    return encode(dict(generatedAt=now, release=release))


def check(public, draft, signed, now, reserve=1024):
    rows = projected(public, draft)
    listing = encode(rows)
    require(0 <= reserve < LEGACY, "Invalid listing reserve")
    require(len(listing) + reserve <= LEGACY,
            f"Projected listing is {len(listing)} bytes (limit {LEGACY}, reserve {reserve})")
    apk = validate_plan(rows[0], signed)
    payload = None
    if not rows[0]["prerelease"]:
        payload = announcement(rows[0], apk, now)
        header_size = sum(len(x) + 1 for x in signed.split(b"\n", 2)[:2])
        require(len(payload) + header_size <= COMPACT, "Compact release would exceed client limit")
    report = dict(tag=rows[0]["tag_name"], listing_bytes=len(listing), listing_remaining=LEGACY-len(listing),
                  plan_bytes=len(signed), plan_remaining=LEGACY-len(signed), reserve=reserve,
                  compact_bytes_with_same_signer=len(payload) + header_size if payload else None)
    return report, listing, payload


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("history", help="Full GitHub REST release list JSON, '-' reads stdin")
    cli.add_argument("plan", type=Path)
    source = cli.add_mutually_exclusive_group(required=True)
    source.add_argument("--draft", type=Path, help="Full REST release object")
    source.add_argument("--tag", help="Select a release from the supplied list, including drafts")
    cli.add_argument("--reserve", type=int, default=1024)
    cli.add_argument("--notes", type=Path, help="Use the exact planned replacement release body")
    channel = cli.add_mutually_exclusive_group()
    channel.add_argument("--stable", action="store_true", help="Project promotion of a preview to stable")
    channel.add_argument("--preview", action="store_true", help="Project a prerelease draft")
    cli.add_argument("--projection", type=Path, help="Optional local fixture for old clients")
    cli.add_argument("--announcement", type=Path, help="Unsigned compact announcement for sign-plan.ps1")
    args = cli.parse_args()
    try:
        history = json.loads(sys.stdin.buffer.read() if args.history == "-" else Path(args.history).read_bytes())
        if args.draft:
            draft = json.loads(args.draft.read_bytes())
        else:
            draft, = [row for row in history if row["tag_name"] == args.tag]
        if args.notes:
            draft = dict(draft, body=args.notes.read_bytes().decode("utf-8"))
        if args.stable or args.preview:
            draft = dict(draft, prerelease=args.preview)
        report, listing, payload = check(history, draft, args.plan.read_bytes(),
                                         int(time.time() * 1000), args.reserve)
        if args.announcement:
            require(payload is not None, "No compact announcement for previews")
            args.announcement.write_bytes(payload)
        if args.projection:
            args.projection.write_bytes(listing)
        print(json.dumps(report))
    except (KeyError, TypeError, ValueError, OSError) as error:
        cli.error(str(error))


if __name__ == "__main__":
    main()
