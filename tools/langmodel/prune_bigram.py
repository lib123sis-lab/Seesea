#!/usr/bin/env python3
"""Prune the bundled voice-correction bigram model to the top-N words.

Tier-1 APK slimming (K305): the shipped `langmodel/zh-bigram.bin` (9.3 MiB) and
`langmodel/vocab.bin` (6.8 MiB) cover the whole ~887k-entry pinyin lexicon, but
dictation correction only ever scores words that the lexicon can produce. This
script keeps the `--keep` most frequent words (default 200,000), drops the rest,
and rebuilds both binaries **in the existing format** so `BigramModel.kt` keeps
working without code changes:

  ZBG1 header + u16 unigrams + u32 offsets + 6-byte entries (next u32, score u16)
  ZBH1 header + sorted i64 FNV-1a hashes of the kept words

Frequency comes from the shipped unigram table itself (quantized log P(word)).
Word strings are recovered by hashing candidate lexicon words (the bigram vocab
stores only hashes), which is also how the before/after coverage is measured.

Evaluation: sample `--eval-lines` sentences from the training corpus and report
token coverage and adjacent-pair bigram coverage before and after pruning.

Run:
  python tools/langmodel/prune_bigram.py \
    --corpus work/corpus/zhwiki.jsonl \
    --lexicon work/lexicon-t7/modern-cn-v3.txt \
    --out-dir work/langmodel-pruned-20261123 --json
"""
from __future__ import annotations

import argparse
import json
import random
import struct
import sys
from collections import Counter
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from train_bigram import is_han, tokenize  # noqa: E402  (same directory helpers)

BIGRAM_MAGIC = b"ZBG1"
VOCAB_MAGIC = b"ZBH1"
HEADER = struct.Struct("<4sIIIIIIffffI")
VOCAB_HEADER = struct.Struct("<4sII")
VERSION = 1


def fnv1a64(word: str) -> int:
    value = 0xCBF29CE484222325
    for byte in word.encode("utf-8"):
        value ^= byte
        value = (value * 0x100000001B3) & 0xFFFFFFFFFFFFFFFF
    return value - (1 << 64) if value >= (1 << 63) else value


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8", errors="replace")


def candidate_words(paths: list[Path]) -> set[str]:
    words: set[str] = set()
    for path in paths:
        if not path.exists():
            print(f"  candidate source missing: {path}", file=sys.stderr)
            continue
        for line in read_text(path).splitlines():
            line = line.strip()
            if not line:
                continue
            if "=" in line:  # t9-all / t9-index / t9-full style
                line = line.split("=", 1)[1]
                for part in line.split("|"):
                    if part and all(is_han(ch) for ch in part):
                        words.add(part)
                continue
            word = line.split()[0] if line.split() else ""
            if word and all(is_han(ch) for ch in word):
                words.add(word)
    return words


def load_model(bigram_path: Path, vocab_path: Path):
    raw = bigram_path.read_bytes()
    magic, version, vocab_count, bigram_count, uo, oo, eo, umin, usc, bmin, bsc, _ = HEADER.unpack_from(raw)
    if magic != BIGRAM_MAGIC or version != VERSION:
        raise SystemExit(f"unexpected bigram header {magic!r} v{version}")
    unigrams = np.frombuffer(raw, dtype="<u2", count=vocab_count, offset=uo).copy()
    offsets = np.frombuffer(raw, dtype="<u4", count=vocab_count + 1, offset=oo).copy()
    entries = np.frombuffer(
        raw, dtype=np.dtype([("next", "<u4"), ("score", "<u2")]), count=bigram_count, offset=eo
    ).copy()

    vraw = vocab_path.read_bytes()
    vmagic, vversion, vcount = VOCAB_HEADER.unpack_from(vraw)
    if vmagic != VOCAB_MAGIC or vversion != VERSION or vcount != vocab_count:
        raise SystemExit(f"vocabulary header mismatch: {vmagic!r} v{vversion} n={vcount}")
    hashes = np.frombuffer(vraw, dtype="<i8", count=vcount, offset=12).copy()
    return {
        "vocab_count": vocab_count,
        "bigram_count": bigram_count,
        "unigrams": unigrams,
        "offsets": offsets,
        "entries": entries,
        "hashes": hashes,
        "umin": umin,
        "usc": usc,
        "bmin": bmin,
        "bsc": bsc,
    }


def recover_words(model, candidates: set[str]) -> dict[int, str]:
    by_hash = {fnv1a64(word): word for word in candidates}
    hashes = model["hashes"]
    found: dict[int, str] = {}
    for index, value in enumerate(hashes.tolist()):
        word = by_hash.get(value)
        if word is not None:
            found[index] = word
    return found


def lexicon_scores(path: Path) -> dict[str, float]:
    """word -> score from the shipped pinyin dictionary (`word pinyin score`)."""
    scores: dict[str, float] = {}
    if not path.exists():
        return scores
    for line in read_text(path).splitlines():
        fields = line.split()
        if len(fields) < 2:
            continue
        word = fields[0]
        try:
            scores[word] = float(fields[-1])
        except ValueError:
            continue
    return scores


def active_ids(model) -> np.ndarray:
    """Ids that actually participate in the model (seen in the corpus)."""
    offsets = model["offsets"].astype(np.int64)
    prev = np.repeat(
        np.arange(model["vocab_count"], dtype=np.int64), np.diff(offsets)
    )
    degree = np.bincount(prev, minlength=model["vocab_count"])
    degree += np.bincount(
        model["entries"]["next"].astype(np.int64), minlength=model["vocab_count"]
    )
    return np.flatnonzero((degree > 0) | (model["unigrams"] > 0))


def choose_keep(model, recovered: dict[int, str], scores: dict[str, float], keep: int) -> np.ndarray:
    """Keep every word the model actually scores, then fill with high-frequency lexicon words.

    Ranking by the corpus unigram alone would fill the budget with the ~875k zero-count
    words in alphabetical order, which throws away the bigram table. The lexicon score
    (negative log probability from the pinyin dictionary) covers all words, so it ranks
    the tail sensibly; the active set is force-kept so bigram coverage does not regress.
    """
    forced = active_ids(model)
    budget = max(0, keep - forced.size)
    ranked = sorted(
        recovered.items(),
        key=lambda item: (-scores.get(item[1], float("inf")), item[1]),
    )
    forced_set = set(forced.tolist())
    keep_list: list[int] = []
    for index, _ in ranked:
        if len(keep_list) >= budget:
            break
        if index not in forced_set:
            keep_list.append(index)
    return np.unique(np.concatenate([forced, np.asarray(keep_list, dtype=np.int64)]))


def rebuild(model, kept: np.ndarray):
    old_to_new = np.full(model["vocab_count"], -1, dtype=np.int64)
    old_to_new[kept] = np.arange(kept.size, dtype=np.int64)

    entries = model["entries"]
    prev = np.repeat(np.arange(model["vocab_count"], dtype=np.int64), np.diff(model["offsets"].astype(np.int64)))
    keep_mask = old_to_new[prev] >= 0
    keep_mask &= old_to_new[entries["next"].astype(np.int64)] >= 0
    new_prev = old_to_new[prev[keep_mask]]
    new_next = old_to_new[entries["next"].astype(np.int64)[keep_mask]]
    new_score = entries["score"][keep_mask]

    vocab_count = kept.size
    offsets = np.zeros(vocab_count + 1, dtype=np.uint32)
    np.add.at(offsets, new_prev + 1, 1)
    offsets = np.cumsum(offsets, dtype=np.uint32)

    unigram_offset = HEADER.size
    offsets_offset = unigram_offset + vocab_count * 2
    if offsets_offset % 4:
        offsets_offset += 4 - offsets_offset % 4
    entries_offset = offsets_offset + (vocab_count + 1) * 4
    header = HEADER.pack(
        BIGRAM_MAGIC,
        VERSION,
        vocab_count,
        new_score.size,
        unigram_offset,
        offsets_offset,
        entries_offset,
        model["umin"],
        model["usc"],
        model["bmin"],
        model["bsc"],
        0,
    )
    out = bytearray(header)
    out += model["unigrams"][kept].tobytes()
    out += b"\x00" * (offsets_offset - len(out))
    out += offsets.tobytes()
    assert len(out) == entries_offset, (len(out), entries_offset)
    packed_entries = np.empty(new_score.size, dtype=np.dtype([("next", "<u4"), ("score", "<u2")]))
    packed_entries["next"] = new_next.astype(np.uint32)
    packed_entries["score"] = new_score
    out += packed_entries.tobytes()

    new_hashes = model["hashes"][kept]
    vocab = bytearray(VOCAB_HEADER.pack(VOCAB_MAGIC, VERSION, vocab_count))
    vocab += new_hashes.astype("<i8").tobytes()
    return bytes(out), bytes(vocab), old_to_new


def sample_sentences(path: Path, count: int, seed: int) -> list[str]:
    text: list[str] = []
    size = path.stat().st_size
    rng = random.Random(seed)
    with path.open("rb") as handle:
        for index in range(count):
            position = rng.randrange(0, max(1, size - 4096))
            handle.seek(position)
            handle.readline()  # discard partial line
            line = handle.readline()
            if not line:
                continue
            try:
                record = json.loads(line)
            except json.JSONDecodeError:
                continue
            if isinstance(record, dict) and isinstance(record.get("completion"), str):
                text.append(record["completion"])
    return text


def pair_keys(model) -> set[int]:
    prev = np.repeat(np.arange(model["vocab_count"], dtype=np.int64), np.diff(model["offsets"].astype(np.int64)))
    return set((prev.astype(np.uint64) << np.uint64(32) | model["entries"]["next"].astype(np.uint64)).tolist())


def evaluate(sentences, lexicon_words, vocab_hashes, bigrams):
    lengths = sorted({len(word) for word in lexicon_words if len(word) <= 8}, reverse=True)
    hash_to_id = {value: index for index, value in enumerate(vocab_hashes.tolist())}
    tokens = 0
    covered = 0
    pairs = 0
    pair_hits = 0
    for sentence in sentences:
        ids = [hash_to_id.get(fnv1a64(token), -1) for token in tokenize(sentence, lexicon_words, lengths)]
        tokens += len(ids)
        covered += sum(1 for value in ids if value >= 0)
        previous = -1
        for current in ids:
            if previous >= 0 and current >= 0:
                pairs += 1
                pair_hits += ((previous << 32) | current) in bigrams
            previous = current
    return {
        "tokens": tokens,
        "tokenCoverage": covered / tokens if tokens else 0.0,
        "pairs": pairs,
        "pairCoverage": pair_hits / pairs if pairs else 0.0,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    repo = Path(__file__).resolve().parents[2]
    parser.add_argument("--bigram", default=str(repo / "app/src/main/assets/langmodel/zh-bigram.bin"))
    parser.add_argument("--vocab", default=str(repo / "app/src/main/assets/langmodel/vocab.bin"))
    parser.add_argument("--out-dir", default=str(repo / "work/langmodel-pruned-20261123"))
    parser.add_argument("--keep", type=int, default=200_000)
    parser.add_argument("--lexicon", default=str(repo.parent / "lexicon-t7/modern-cn-v3.txt"))
    parser.add_argument("--candidates", nargs="*", default=None)
    parser.add_argument("--corpus", default=str(repo.parent / "corpus/zhwiki.jsonl"))
    parser.add_argument("--eval-lines", type=int, default=20_000)
    parser.add_argument("--eval-seed", type=int, default=20261123)
    parser.add_argument("--apply", action="store_true", help="copy the pruned bins into app/src/main/assets/langmodel")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()

    repo = Path(__file__).resolve().parents[2]
    bigram_path = Path(args.bigram)
    vocab_path = Path(args.vocab)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    model = load_model(bigram_path, vocab_path)
    lexicon_path = Path(args.lexicon)
    candidates = set()
    candidate_paths = [Path(p) for p in args.candidates] if args.candidates else []
    if not candidate_paths:
        assets = repo / "app/src/main/assets/usr/share/fcitx5/pinyin"
        candidate_paths = [
            lexicon_path,
            assets / "t9-all.txt",
            assets / "t9-index.txt",
            assets / "t9-full.txt",
        ]
    candidates |= candidate_words(candidate_paths)
    if lexicon_path.exists():
        candidates |= candidate_words([lexicon_path])
    print(f"candidate words: {len(candidates):,}")
    recovered = recover_words(model, candidates)
    print(f"recovered {len(recovered):,} / {model['vocab_count']:,} vocabulary words by hash")
    scores = lexicon_scores(lexicon_path)
    print(f"lexicon scores: {len(scores):,}")

    kept = choose_keep(model, recovered, scores, args.keep)
    new_bigram, new_vocab, _ = rebuild(model, kept)
    (out_dir / "zh-bigram.bin").write_bytes(new_bigram)
    (out_dir / "vocab.bin").write_bytes(new_vocab)

    result = {
        "keep": int(kept.size),
        "old": {
            "vocabCount": model["vocab_count"],
            "bigramCount": model["bigram_count"],
            "bigramBytes": bigram_path.stat().st_size,
            "vocabBytes": vocab_path.stat().st_size,
        },
        "new": {
            "vocabCount": int(kept.size),
            "bigramCount": int(new_bigram and struct.unpack_from("<II", new_bigram, 8)[1]),
            "bigramBytes": len(new_bigram),
            "vocabBytes": len(new_vocab),
        },
    }

    if args.corpus and Path(args.corpus).exists() and args.eval_lines > 0:
        sentences = sample_sentences(Path(args.corpus), args.eval_lines, args.eval_seed)
        lexicon_words = candidate_words([lexicon_path]) if lexicon_path.exists() else candidates
        old_pairs = pair_keys(model)
        new_pairs = pair_keys(
            {
                "vocab_count": int(kept.size),
                "offsets": np.frombuffer(new_bigram, dtype="<u4", count=kept.size + 1, offset=struct.unpack_from("<I", new_bigram, 20)[0]).copy(),
                "entries": np.frombuffer(new_bigram, dtype=np.dtype([("next", "<u4"), ("score", "<u2")]), count=result["new"]["bigramCount"], offset=struct.unpack_from("<I", new_bigram, 24)[0]).copy(),
            }
        )
        result["eval"] = {
            "sentences": len(sentences),
            "before": evaluate(sentences, lexicon_words, model["hashes"], old_pairs),
            "after": evaluate(sentences, lexicon_words, model["hashes"][kept], new_pairs),
        }

    if args.apply:
        assets = repo / "app/src/main/assets/langmodel"
        (assets / "zh-bigram.bin").write_bytes(new_bigram)
        (assets / "vocab.bin").write_bytes(new_vocab)
        result["applied"] = str(assets)

    (out_dir / "prune-report.json").write_text(json.dumps(result, indent=2, ensure_ascii=False), encoding="utf-8")
    if args.json:
        print(json.dumps(result, indent=2, ensure_ascii=False))
    else:
        if "eval" in result:
            before, after = result["eval"]["before"], result["eval"]["after"]
            print(
                f"eval on {result['eval']['sentences']} sentences: token coverage "
                f"{before['tokenCoverage']:.4f} -> {after['tokenCoverage']:.4f}, pair coverage "
                f"{before['pairCoverage']:.4f} -> {after['pairCoverage']:.4f}"
            )
        print(
            f"vocab {result['old']['vocabCount']:,} -> {result['new']['vocabCount']:,}, "
            f"bigrams {result['old']['bigramCount']:,} -> {result['new']['bigramCount']:,}, "
            f"bytes {result['old']['bigramBytes'] + result['old']['vocabBytes']:,} -> "
            f"{result['new']['bigramBytes'] + result['new']['vocabBytes']:,}"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
