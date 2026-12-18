#!/usr/bin/env python3
"""Check links and the single-source-of-truth rules for the four core docs.

The four documents are:

* ``PROJECT_STATUS.md``   -- current state snapshot
* ``CHANGELOG.md``        -- per-version change history
* ``docs/HANDOVER.md``    -- onboarding / recovery steps
* ``docs/RELEASES.md``    -- the only home for release facts

The checker verifies:

1. every relative Markdown link points at an existing file;
2. every ``#anchor`` points at an existing heading (GitHub slug rules);
3. the four documents cross-link each other;
4. release fingerprints (tag + size + SHA-256) are not duplicated outside
   ``docs/RELEASES.md``.

No network access is required.
"""

from __future__ import annotations

import argparse
import re
import sys
import unicodedata
from dataclasses import dataclass
from pathlib import Path

CORE_DOCS = [
    "PROJECT_STATUS.md",
    "CHANGELOG.md",
    "docs/HANDOVER.md",
    "docs/RELEASES.md",
]
OPTIONAL_DOCS = ["docs/README.md", "docs/DEVELOPMENT_STANDARD.md"]

# doc -> canonical repo-relative targets it must link to
REQUIRED_LINKS: dict[str, list[str]] = {
    "PROJECT_STATUS.md": [
        "docs/RELEASES.md",
        "docs/HANDOVER.md",
        "CHANGELOG.md",
        "docs/README.md",
        "docs/DEVELOPMENT_STANDARD.md",
    ],
    "CHANGELOG.md": ["docs/RELEASES.md", "PROJECT_STATUS.md", "docs/HANDOVER.md"],
    "docs/HANDOVER.md": [
        "PROJECT_STATUS.md",
        "CHANGELOG.md",
        "docs/RELEASES.md",
        "docs/DEVELOPMENT_STANDARD.md",
        "docs/README.md",
    ],
    "docs/RELEASES.md": [
        "PROJECT_STATUS.md",
        "CHANGELOG.md",
        "docs/HANDOVER.md",
        "docs/DEVELOPMENT_STANDARD.md",
    ],
    "docs/README.md": [
        "PROJECT_STATUS.md",
        "CHANGELOG.md",
        "docs/HANDOVER.md",
        "docs/RELEASES.md",
        "docs/DEVELOPMENT_STANDARD.md",
    ],
    "docs/DEVELOPMENT_STANDARD.md": [
        "docs/RELEASES.md",
        "docs/HANDOVER.md",
        "docs/README.md",
    ],
}

LINK_RE = re.compile(r"!?\[[^\]]*\]\(\s*(?:<([^>]+)>|([^)\s]+))(?:\s+[\"'][^)]*[\"'])?\s*\)")
HEADING_RE = re.compile(r"^(#{1,6})\s+(.+?)\s*$")
FENCE_RE = re.compile(r"^\s*(```+|~~~+)")
TAG_RE = re.compile(r"v\d+\.\d+\.\d+-\d+")
SIZE_RE = re.compile(r"\d{1,3}(?:,\d{3}){2,}\s*B\b")
SHA_RE = re.compile(r"\b[0-9a-f]{64}\b")
HTML_ANCHOR_RE = re.compile(r"<a\s+[^>]*name=[\"']([^\"']+)[\"']", re.IGNORECASE)


@dataclass
class Finding:
    level: str  # error | warning
    doc: str
    line: int
    message: str

    def format(self) -> str:
        return f"{self.level.upper():7} {self.doc}:{self.line}: {self.message}"


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def strip_fenced(lines: list[str]) -> list[tuple[int, str]]:
    """Return (1-based line number, text) outside fenced code blocks."""

    kept: list[tuple[int, str]] = []
    fence: str | None = None
    for number, raw in enumerate(lines, start=1):
        match = FENCE_RE.match(raw)
        if match:
            marker = match.group(1)[0] * 3
            if fence is None:
                fence = marker
            elif fence == marker:
                fence = None
            continue
        if fence is None:
            kept.append((number, raw))
    return kept


def strip_inline_code(text: str) -> str:
    return re.sub(r"`[^`]*`", "", text)


def github_slug(text: str) -> str:
    text = re.sub(r"<[^>]+>", "", text)
    text = re.sub(r"!\[[^\]]*\]\([^)]*\)", "", text)
    text = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", text)
    text = text.strip().lower()
    out: list[str] = []
    for char in text:
        category = unicodedata.category(char)
        if char.isalnum() or char in "-_ " or category.startswith("L"):
            out.append(char)
    slug = "".join(out).replace(" ", "-")
    return slug.strip("-")


def doc_anchors(path: Path) -> set[str]:
    text = path.read_text(encoding="utf-8", errors="replace")
    lines = text.splitlines()
    seen: dict[str, int] = {}
    anchors: set[str] = set()
    for _, line in strip_fenced(lines):
        match = HEADING_RE.match(line)
        if not match:
            for anchor in HTML_ANCHOR_RE.findall(line):
                anchors.add(anchor)
            continue
        base = github_slug(match.group(2))
        if not base:
            continue
        count = seen.get(base, 0)
        anchors.add(base if count == 0 else f"{base}-{count}")
        seen[base] = count + 1
    return anchors


def iter_links(path: Path) -> list[tuple[int, str]]:
    text = path.read_text(encoding="utf-8", errors="replace")
    links: list[tuple[int, str]] = []
    for number, line in strip_fenced(text.splitlines()):
        for match in LINK_RE.finditer(strip_inline_code(line)):
            target = (match.group(1) or match.group(2) or "").strip()
            if target:
                links.append((number, target))
    return links


def is_external(target: str) -> bool:
    return bool(
        re.match(r"^(?:[a-z][a-z0-9+.-]*:)?//", target, re.IGNORECASE)
        or target.startswith("mailto:")
        or target.startswith("tel:")
        or target.startswith("data:")
    )


def resolve_target(doc: Path, root: Path, target: str) -> tuple[Path | None, str | None, str]:
    """Return (absolute path, anchor, display target)."""

    clean = target.strip()
    if clean.startswith("<") and clean.endswith(">"):
        clean = clean[1:-1]
    anchor = None
    if "#" in clean:
        clean, anchor = clean.split("#", 1)
        anchor = anchor.strip() or None
    clean = clean.strip()
    if not clean:
        return doc, anchor, target
    decoded = clean.replace("%20", " ")
    path = Path(decoded)
    absolute = path if path.is_absolute() else (doc.parent / path)
    try:
        absolute = absolute.resolve()
    except OSError:
        return None, anchor, target
    return absolute, anchor, target


def canonical(path: Path, root: Path) -> str:
    try:
        return path.resolve().relative_to(root.resolve()).as_posix()
    except ValueError:
        return path.as_posix()


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", default=None)
    parser.add_argument("--strict", action="store_true", help="把 warning 也当作失败")
    args = parser.parse_args(argv)

    root = Path(args.root).resolve() if args.root else repo_root()
    docs = CORE_DOCS + [d for d in OPTIONAL_DOCS if (root / d).is_file()]
    findings: list[Finding] = []
    link_counts: dict[str, int] = {}

    # Cache anchors per file.
    anchor_cache: dict[Path, set[str]] = {}

    for rel in docs:
        doc = root / rel
        if not doc.is_file():
            findings.append(Finding("error", rel, 0, "文件不存在"))
            continue
        links = iter_links(doc)
        link_counts[rel] = len(links)
        resolved_targets: set[str] = set()
        for number, target in links:
            if is_external(target) or target.startswith("//"):
                continue
            absolute, anchor, display = resolve_target(doc, root, target)
            if absolute is None:
                findings.append(Finding("error", rel, number, f"链接无法解析: {display}"))
                continue
            canonical_target = canonical(absolute, root)
            resolved_targets.add(canonical_target)
            if not absolute.exists():
                findings.append(Finding("error", rel, number, f"链接目标不存在: {display}"))
                continue
            if anchor and absolute.suffix.lower() == ".md":
                if absolute not in anchor_cache:
                    anchor_cache[absolute] = doc_anchors(absolute)
                if anchor not in anchor_cache[absolute]:
                    findings.append(
                        Finding("error", rel, number, f"锚点不存在: {display}#{anchor}")
                    )
        required = REQUIRED_LINKS.get(rel)
        if required:
            missing = [target for target in required if target not in resolved_targets]
            for target in missing:
                findings.append(Finding("error", rel, 0, f"缺少必需交叉链接: {target}"))

    # Single-source checks: release fingerprints belong to docs/RELEASES.md.
    for rel in ["PROJECT_STATUS.md", "docs/HANDOVER.md"]:
        doc = root / rel
        if not doc.is_file():
            continue
        for number, line in enumerate(doc.read_text(encoding="utf-8").splitlines(), start=1):
            if line.lstrip().startswith("```"):
                continue
            has_tag = bool(TAG_RE.search(line))
            has_size = bool(SIZE_RE.search(line))
            has_sha = bool(SHA_RE.search(line))
            current_marker = re.search(r"最近(?:一次)?(?:Release|发布|构建|出包)|当前\s*Latest", line)
            if ((has_tag and (has_size or has_sha)) or (current_marker and (has_size or has_sha))) and "RELEASES" not in line:
                    findings.append(
                        Finding(
                            "error",
                            rel,
                            number,
                            "发布指纹（tag/大小/SHA-256）只能写在 docs/RELEASES.md；此处改为链接",
                        )
                    )
            if re.match(r"^\s{0,3}#{1,6}\s", line) and re.search(r"发布(台账|摘要)", line):
                findings.append(
                    Finding("warning", rel, number, "发布摘要应放在 docs/RELEASES.md，此处保留链接即可")
                )

    # CHANGELOG must not claim to be the current release ledger.
    changelog = root / "CHANGELOG.md"
    if changelog.is_file():
        for number, line in enumerate(changelog.read_text(encoding="utf-8").splitlines()[:40], start=1):
            if re.search(r"(当前|最新)\s*Latest|最新 Release", line, re.IGNORECASE) and "RELEASES" not in line:
                findings.append(
                    Finding("warning", "CHANGELOG.md", number, "当前发布状态请链接 docs/RELEASES.md，不要在本文件重复")
                )

    # README/DEVELOPMENT_STANDARD should have one-sentence role rules.
    for rel, needle in [
        ("docs/README.md", "发布事实"),
        ("docs/DEVELOPMENT_STANDARD.md", "唯一来源"),
    ]:
        doc = root / rel
        if doc.is_file() and needle not in doc.read_text(encoding="utf-8"):
            findings.append(Finding("warning", rel, 0, f"缺少职责边界说明关键词「{needle}」"))

    errors = [f for f in findings if f.level == "error"]
    warnings = [f for f in findings if f.level == "warning"]
    for finding in findings:
        print(finding.format())

    for rel, count in link_counts.items():
        print(f"checked {rel}: {count} link(s)")
    print(f"\n{len(errors)} error(s), {len(warnings)} warning(s)")
    if errors or (args.strict and warnings):
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
