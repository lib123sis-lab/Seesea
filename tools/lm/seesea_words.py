"""Word boundaries for LM training. Keep phonetic codes out of the token vocabulary."""
from pathlib import Path


def load_dict_words(repo_root):
    words = set()
    for relative, kind in [
        ("app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt", "full"),
        ("app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt", "initials"),
        ("app/src/main/assets/lexicon/readings.tsv", "word"),
        ("tools/t9_curated.tsv", "word"),
        ("app/src/main/assets/ranking/common-phrases.tsv", "phrase"),
    ]:
        with (Path(repo_root) / relative).open(encoding="utf-8-sig") as handle:
            for line in handle:
                if not line.strip() or line.startswith("#"):
                    continue
                if kind in ("full","initials"):
                    code, body = line.rstrip().split("=",1)
                    parts = body.split("|")
                    if not code.isdigit() or (kind == "full" and len(parts)%2):
                        raise ValueError(f"Invalid bucket {code} in {relative}")
                    words.update(parts[::2] if kind == "full" else parts)
                else:
                    fields = line.rstrip().split("\t")
                    words.add(fields[1 if kind == "phrase" else 0])
    return {word for word in words if 1 <= len(word) <= 8 and not word.isdigit()}
