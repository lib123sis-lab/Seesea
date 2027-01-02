# SPDX-License-Identifier: LGPL-2.1-or-later
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import blind


class VotingTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        path = Path(folder.name) / "input"
        self.out = path.parent / "forms"
        path.write_text("\n".join(json.dumps(dict(id=str(i), family=str(i), source=str(i),
                                                  reference="r", candidate="c"))
                                  for i in range(5)), encoding="utf-8")
        blind.prepare(path, self.out)

    def test_missing_review_is_not_a_tie(self):
        with self.assertRaises(ValueError):
            blind.score(self.out)

    def test_majority_denominator_and_integrity(self):
        for i in range(1, 4):
            file = self.out / f"reader-{i}.jsonl"
            batch = blind.rows(file)
            for key, row in batch.items():
                choice = "A" if row["A"] == "c" else "B"
                row.update(vote=choice if i < 3 and key != "0" else "tie", factsA=True,
                           factsB=True, toneA=True, toneB=True)
                if key == "1":
                    row["facts" + choice] = False
            file.write_text("\n".join(map(json.dumps, batch.values())), encoding="utf-8")
        result = blind.score(self.out)
        self.assertEqual((4, .8, ["1"]), (result["wins"], result["share"], result["disputed_facts"]))
        self.assertFalse(result["meets_vote_threshold"])
        file.write_text(file.read_text(encoding="utf-8").replace('"c"', '"changed"'), encoding="utf-8")
        with self.assertRaises(ValueError):
            blind.score(self.out)
