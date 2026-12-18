#!/usr/bin/env python3
"""Generate nine-key supplementary data: curated additions, t9-abbrev, t9-polyphone.

- Appends up to --per-category place/person/idiom words (pinyin taken from the
  shared corpus) to tools/t9_curated.tsv, idempotently.
- Derives `ninekey/t9-abbrev.tsv` from the first word of every 2..4-digit
  index bucket plus every curated word (initial code and full-pinyin code).
- Derives `ninekey/t9-polyphone.tsv` from word/pinyin pairs in t9-full.txt.
"""
import argparse, os, re, sys
from collections import Counter, defaultdict

HAN = re.compile(r"^[\u4e00-\u9fff]+$")
SYLL = re.compile(r"^[a-z]+$")
DIG = {"a":"2","b":"2","c":"2","d":"3","e":"3","f":"3","g":"4","h":"4","i":"4",
       "j":"5","k":"5","l":"5","m":"6","n":"6","o":"6","p":"7","q":"7","r":"7",
       "s":"7","t":"8","u":"8","v":"8","w":"9","x":"9","y":"9","z":"9"}
DIGITS = str.maketrans("abcdefghijklmnopqrstuvwxyz", "22233344455566677778889999")
CATEGORIES = [("places", "t9-sources/THUOCL_diming.txt"), ("persons", "t9-sources/THUOCL_lishimingren.txt"),
              ("idioms", "t9-sources/THUOCL_chengyu.txt")]

def digits(text):
    return text.lower().translate(DIGITS)

def load_corpus(path):
    m = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            p = line.rstrip("\n").split("\t")
            if len(p) >= 2 and HAN.match(p[0]):
                m.setdefault(p[0], p[1])
    return m

def load_curated(path):
    rows, seen = [], set()
    if not os.path.exists(path):
        return rows, seen
    with open(path, encoding="utf-8") as f:
        for line in f:
            if line.startswith("#") or not line.strip():
                continue
            p = line.rstrip("\n").split("\t")
            if len(p) < 2:
                continue
            rows.append(p)
            seen.add(p[0])
    return rows, seen

def read_category(path, corpus, curated_seen, limit):
    entries = []
    with open(path, encoding="utf-8", errors="ignore") as f:
        for line in f:
            p = line.split()
            if len(p) < 2:
                continue
            word = p[0]
            try: freq = float(p[-1])
            except ValueError: continue
            if not HAN.match(word) or not (2 <= len(word) <= 6): continue
            if word in curated_seen or word not in corpus: continue
            entries.append((freq, word, corpus[word]))
    entries.sort(key=lambda x: (-x[0], len(x[1]), x[1]))
    return entries[:limit]

def main():
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    ws = os.path.dirname(root)
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", default=os.path.join(ws, "work", "t9-corpus6.txt"))
    ap.add_argument("--curated", default=os.path.join(root, "tools", "t9_curated.tsv"))
    ap.add_argument("--index", default=os.path.join(root, "app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt"))
    ap.add_argument("--full", default=os.path.join(root, "app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt"))
    ap.add_argument("--abbrev", default=os.path.join(root, "app/src/main/assets/ninekey/t9-abbrev.tsv"))
    ap.add_argument("--polyphone", default=os.path.join(root, "app/src/main/assets/ninekey/t9-polyphone.tsv"))
    ap.add_argument("--per-category", type=int, default=60)
    ap.add_argument("--append-curated", action="store_true")
    ap.add_argument("--no-abbrev", action="store_true")
    ap.add_argument("--no-polyphone", action="store_true")
    args = ap.parse_args()

    curated, seen = load_curated(args.curated)
    corpus = load_corpus(args.corpus) if args.append_curated else {}

    added = 0
    if args.append_curated:
        for label, rel in CATEGORIES:
            picked = read_category(os.path.join(ws, rel), corpus, seen, args.per_category)
            for freq, word, pinyin in picked:
                curated.append([word, pinyin, "1000.0"])
                seen.add(word)
                added += 1
            print(f"{label}: +{len(picked)}")
        # pin the S2 acceptance abbreviations
        for word, pinyin in [("中国电信", "zhong'guo'dian'xin")]:
            if word not in seen and word in corpus:
                curated.append([word, pinyin, "1000.0"]); seen.add(word); added += 1
        with open(args.curated, "w", encoding="utf-8", newline="\n") as f:
            for row in curated:
                f.write("\t".join(row) + "\n")
        print(f"curated: +{added} -> {len(curated)} rows")

    # ---- abbreviations ----
    if not args.no_abbrev:
        mapping = {}
        with open(args.index, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                key, words = line.split("=", 1)
                if not (2 <= len(key) <= 4):
                    continue
                first = words.split("|")[0]
                if first:
                    mapping.setdefault(key, first)
        for row in curated:
            word, pinyin = row[0], row[1]
            if not HAN.match(word) or not pinyin:
                continue
            if len(row) >= 4 and row[3].strip():
                keys = [k for k in row[3].split(",") if k]
            else:
                syllables = [s for s in pinyin.replace("u:", "v").split("'") if s]
                if not syllables or not all(SYLL.match(s) for s in syllables):
                    continue
                keys = []
                initials_code = "".join(s[0] for s in syllables)
                if 2 <= len(initials_code) <= 6:
                    keys.append(digits(initials_code))
                keys.append(digits("".join(syllables)))
            for key in keys:
                key = "".join(ch for ch in key if ch in "23456789")
                if len(key) >= 2:
                    mapping.setdefault(key, word)
        PINNED = {
            "97": "战双", "458": "海伦汀", "2259": "保持联系", "5259": "可不可以",
            "53543": "克尔凯郭尔", "62": "牛逼", "9439": "中国电信",
            "596": "可以吗", "42622": "好吧", "49559397": "关于莉莉周的一切",
        }
        mapping.update(PINNED)
        with open(args.abbrev, "w", encoding="utf-8", newline="\n") as f:
            for key in sorted(mapping, key=lambda k: (len(k), k)):
                f.write(f"{key}\t{mapping[key]}\n")
        print(f"abbrev: {len(mapping)} rows")

    # ---- polyphones ----
    if not args.no_polyphone:
        readings = defaultdict(Counter)
        with open(args.full, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                _, payload = line.split("=", 1)
                tokens = payload.split("|")
                for i in range(0, len(tokens) - 1, 2):
                    word, pinyin = tokens[i], tokens[i + 1]
                    syllables = [s for s in pinyin.split("'") if s]
                    if not HAN.match(word) or len(word) != len(syllables):
                        continue
                    for ch, syl in zip(word, syllables):
                        if SYLL.match(syl):
                            readings[ch][syl] += 1
        rows = []
        for ch, counts in readings.items():
            if len(counts) < 2:
                continue
            ordered = [s for s, _ in counts.most_common()]
            total = sum(counts.values())
            rows.append((total, ch, ",".join(ordered)))
        rows.sort(key=lambda r: (-r[0], r[1]))
        with open(args.polyphone, "w", encoding="utf-8", newline="\n") as f:
            f.write("# polyphonic characters: char<TAB>reading1,reading2,...\n")
            for total, ch, joined in rows:
                f.write(f"{ch}\t{joined}\n")
        print(f"polyphone: {len(rows)} chars")

if __name__ == "__main__":
    main()
