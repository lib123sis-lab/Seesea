# SPDX-License-Identifier: LGPL-2.1-or-later
"""Small exact-byte fixtures; no third-party data and no phone private content."""
import itertools
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "tools" / "lexicon"))
from deduplicate_downloadables import deduplicate, spelling, word_key


class DeduplicateDownloadablesTest(unittest.TestCase):
    def test_staged_daily_preserves_previously_reviewed_reading_fixes(self):
        # PR26 staging was derived from old TSVs. Do not reintroduce known bad
        # readings when these staged sources later become downloadable packs.
        staged = ROOT / "data/lexicon/staged-dedup-20261022/daily-vocabulary.tsv"
        readings = {parts[0]: parts[1] for line in staged.read_text(encoding="utf-8").splitlines()[1:]
                    if len(parts := line.split("\t")) >= 2}
        changes = json.loads((ROOT / "data/lexicon/v057/changes.json").read_text(encoding="utf-8"))
        for change in changes["changes"]:
            self.assertEqual(readings[change["word"]], change["after"], change["word"])

    def test_normalization_and_polyphonic_readings(self):
        self.assertEqual(spelling("Chong Qing"), "chong'qing")
        self.assertEqual(spelling(" LÜ SE "), "lv'se")
        self.assertEqual(word_key(" 重行 "), "重行")

    def test_priority_and_original_sources_unchanged(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            builtin = directory / "builtin.txt"
            rime = directory / "rime.yaml"
            thuocl = directory / "thuocl.txt"
            sogou = directory / "sogou.txt"
            builtin.write_text("中国 zhong'guo 0\n", encoding="utf-8")
            rime.write_text(
                "# Rime dictionary\nname: base\n...\n"
                "中国\tzhong guo\t20\n"
                "重庆\tchong qing\t5\n"
                "重庆\tchong qing\t1\n"
                "重行\tzhong hang\t4\n", encoding="utf-8")
            thuocl.write_text("重庆\t100\n新词\t10\n", encoding="utf-8")
            sogou.write_text("重行 chong'xing 0\n新词 xin'ci 0\n", encoding="utf-8")
            before = [file.read_bytes() for file in (builtin, rime, thuocl, sogou)]
            reports = deduplicate(
                [("builtin", "libime", builtin)],
                [("rime-ice", "rime", rime), ("thuocl", "thuocl", thuocl),
                 ("sogou", "libime", sogou)],
                directory / "out", overrides={"重庆": "chong'qing", "新词": "xin'ci"}
            )
            self.assertEqual(reports["packs"]["rime-ice"]["unique"], 2)
            self.assertEqual(reports["packs"]["thuocl"]["unique"], 1)
            self.assertEqual(reports["packs"]["sogou"]["unique"], 1)
            self.assertEqual((directory / "out" / "thuocl.txt").read_text(encoding="utf-8"),
                             "新词 xin'ci 0\n")
            self.assertEqual((directory / "out" / "sogou.txt").read_text(encoding="utf-8"),
                             "重行 chong'xing 0\n")
            self.assertEqual(before, [file.read_bytes() for file in (builtin, rime, thuocl, sogou)])

    def test_pinyin_distinct_keys_remain_distinct(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            a = root / "a.txt"
            b = root / "b.txt"
            a.write_text("行长 hang'zhang 0\n", encoding="utf-8")
            b.write_text("行长 xing'zhang 0\n", encoding="utf-8")
            rep = deduplicate([], [("first", "libime", a), ("second", "libime", b)],
                              root / "out")
            self.assertEqual(rep["artifacts"]["first"]["entries"], 1)
            self.assertEqual(rep["artifacts"]["second"]["entries"], 1)


    def test_active_subset_rebuilds_from_original_and_retains_other_readings(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            a, b = root / "a.tsv", root / "b.tsv"
            a.write_text("重庆\tchong qing\n", encoding="utf-8")
            b.write_text("重庆\tchong qing\n重庆\tzhong qing\n", encoding="utf-8")
            packs = [("first", "tsv", a), ("second", "tsv", b)]
            both = deduplicate([], packs, root / "both")
            subset = deduplicate([], packs, root / "subset", active_packs=["second"])
            self.assertEqual(both["artifacts"]["second"]["entries"], 1)
            self.assertEqual((root / "subset/second.txt").read_text(encoding="utf-8"),
                             "重庆 chong'qing 0\n重庆 zhong'qing 0\n")
            self.assertFalse((root / "subset/first.txt").exists())
            self.assertEqual(subset["active_packs"], ["second"])
            self.assertEqual(subset["inactive_packs"], ["first"])
            self.assertEqual(subset["priority"], ["second"])
            self.assertFalse(subset["distributable"])
            self.assertFalse(subset["native_ranking_validated"])
            self.assertIn("cost=0", subset["warning"])
            self.assertIn("THUOCL", " ".join(subset["limitations"]))

    def test_invalid_pack_definitions_or_active_selections_fail_without_outputs(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            a = root / "a.tsv"
            a.write_text("合成\the cheng\n", encoding="utf-8")
            packs = [("first", "tsv", a)]
            for active in ([], ["missing"], ["first", "first"], [""]):
                with self.subTest(active=active), self.assertRaises(ValueError):
                    deduplicate([], packs, root / "out", active_packs=active)
            for definitions in ([], packs * 2, [("builtin", "tsv", a)],
                                [("bad/id", "tsv", a)]):
                with self.subTest(definitions=definitions), self.assertRaises(ValueError):
                    deduplicate([], definitions, root / "out")
            with self.assertRaises(FileNotFoundError):
                deduplicate([], packs + [("inactive", "tsv", root / "missing")],
                            root / "out", active_packs=["first"])
            self.assertFalse((root / "out").exists())

    def test_cli_repeated_active_pack_respects_declared_priority_and_reports_subset(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            a, b, c = [root / (name + ".tsv") for name in "abc"]
            for path in (a, b, c):
                path.write_text("合成\the cheng\n", encoding="utf-8")
            command = [sys.executable, str(ROOT / "tools/lexicon/deduplicate_downloadables.py")]
            for name, path in zip(("first", "second", "third"), (a, b, c)):
                command += ["--pack", f"{name}:tsv:{path}"]
            result = subprocess.run(command + ["--active-pack", "third", "--active-pack", "second",
                                    "--out", str(root / "out")], capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            report = json.loads(result.stdout)
            self.assertEqual(report["active_packs"], ["second", "third"])
            self.assertEqual(report["requested_active_packs"], ["third", "second"])
            self.assertEqual(report["artifacts"]["second"]["entries"], 1)
            self.assertEqual(report["artifacts"]["third"]["entries"], 0)
            self.assertFalse((root / "out/first.txt").exists())
            invalid = subprocess.run(command + ["--active-pack", "missing", "--out", str(root / "bad")],
                                     capture_output=True, text=True)
            self.assertNotEqual(invalid.returncode, 0)
            self.assertFalse((root / "bad").exists())

    def test_existing_output_cannot_mix_artifacts_from_a_different_subset(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            a = root / "a.tsv"
            a.write_text("合成\the cheng\n", encoding="utf-8")
            packs = [("first", "tsv", a), ("second", "tsv", a)]
            deduplicate([], packs, root / "out")
            before = {p.name: p.read_bytes() for p in (root / "out").iterdir()}
            with self.assertRaises(ValueError):
                deduplicate([], packs, root / "out", active_packs=["second"])
            self.assertEqual(before, {p.name: p.read_bytes() for p in (root / "out").iterdir()})

    def test_every_nonempty_combination_preserves_original_word_reading_union_minus_base(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            base = root / "base.txt"
            base.write_text("中国 zhong'guo 3\n", encoding="utf-8")
            data = {
                "first": {("中国", "zhong'guo"), ("重庆", "chong'qing")},
                "second": {("重庆", "chong'qing"), ("重庆", "zhong'qing")},
                "third": {("新词", "xin'ci"), ("重庆", "chong'qing")},
            }
            packs = []
            for name, rows in data.items():
                path = root / (name + ".txt")
                path.write_text("".join(f"{word} {pinyin} 42\n" for word, pinyin in sorted(rows)), encoding="utf-8")
                packs.append((name, "libime", path))
            originals = {path: path.read_bytes() for _, _, path in packs}
            for count in range(1, 4):
                for active in itertools.combinations(data, count):
                    report = deduplicate([("builtin", "libime", base)], packs,
                                         root / ("out-" + "-".join(active)), active_packs=list(active))
                    emitted = []
                    for artifact in report["artifacts"].values():
                        emitted.extend(tuple(line.split()[:2]) for line in Path(artifact["source"]).read_text(encoding="utf-8").splitlines())
                    self.assertEqual(set(emitted), set.union(*(data[name] for name in active)) - {("中国", "zhong'guo")})
                    self.assertEqual(len(emitted), len(set(emitted)))
                    self.assertEqual(set(report["packs"]), set(active))
            self.assertEqual(originals, {path: path.read_bytes() for _, _, path in packs})

    def test_cli_rejects_missing_duplicate_and_unknown_pack_before_writing(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            a = root / "a.tsv"
            a.write_text("合成\the cheng\n", encoding="utf-8")
            executable = [sys.executable, str(ROOT / "tools/lexicon/deduplicate_downloadables.py")]
            cases = [[], ["--pack", f"first:tsv:{a}", "--pack", f"first:tsv:{a}"],
                     ["--pack", f"first:tsv:{root / 'missing'}"],
                     ["--pack", f"first:tsv:{a}", "--active-pack", "first", "--active-pack", "first"],
                     ["--pack", f"first:tsv:{a}", "--active-pack", ""]]
            for number, arguments in enumerate(cases):
                out = root / f"out-{number}"
                result = subprocess.run(executable + arguments + ["--out", str(out)], capture_output=True, text=True)
                self.assertNotEqual(result.returncode, 0, arguments)
                self.assertFalse(out.exists(), arguments)

if __name__ == "__main__":
    unittest.main()
