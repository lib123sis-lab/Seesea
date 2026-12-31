# SPDX-License-Identifier: LGPL-2.1-or-later
import hashlib
import json
import unittest

from check_update_capacity import check, encode, projected, LEGACY, COMPACT, REPO


class UpdateCapacityTest(unittest.TestCase):
    def setUp(self):
        self.history = [dict(draft=False, tag_name=f"v0.{n}", body="旧版本") for n in range(80, 70, -1)]
        self.target = "a" * 64
        self.plan = b"Y2VydA==\nc2ln\n" + encode(dict(target=self.target, size=100, hashes=[self.target]))
        self.draft = dict(draft=True, tag_name="v0.81-1762", prerelease=False,
                          body="### 0.81 更新（1762）\n- 修复候选备份和恢复\n### 安装\n下载说明",
                          assets=[dict(name="Seesea-0.81-arm64-v8a.apk", size=100, state="uploaded",
                                       digest="sha256:" + self.target)])
        self.install_plan(self.plan)

    def install_plan(self, plan):
        self.draft["assets"][1:] = [dict(name=self.target + ".plan", size=len(plan), state="uploaded",
                                         digest="sha256:" + hashlib.sha256(plan).hexdigest())]

    def test_project_actual_wire_shape_without_changing_input(self):
        report, listing, payload = check(self.history, self.draft, self.plan, 123456)
        rows = json.loads(listing)
        self.assertEqual(len(rows), 10)
        self.assertEqual(rows[-1]["tag_name"], "v0.72")
        self.assertTrue(self.draft["draft"])
        self.assertFalse(rows[0]["draft"])
        self.assertEqual(LEGACY-len(listing), report["listing_remaining"])
        self.assertLess(report["compact_bytes_with_same_signer"], COMPACT)
        compact = json.loads(payload)
        self.assertEqual(len(compact["release"]["assets"]), 1)
        self.assertNotIn("下载说明", compact["release"]["body"])
        self.assertTrue(compact["release"]["assets"][0]["browser_download_url"].startswith(REPO))
        self.assertEqual(rows, projected([rows[0], *self.history], self.draft))

    def test_legacy_limit_uses_utf8_bytes_and_signed_envelope(self):
        size = len(encode(projected(self.history, self.draft)))
        self.history[0]["extra"] = "界" * ((LEGACY-size)//3)
        with self.assertRaisesRegex(ValueError, "Projected listing"):
            check(self.history, self.draft, self.plan, 1, reserve=0)
        self.history[0].pop("extra")
        plan = self.plan.ljust(LEGACY, b" ")
        self.install_plan(plan)
        self.assertEqual(0, check(self.history, self.draft, plan, 1)[0]["plan_remaining"])
        with self.assertRaisesRegex(ValueError, "Signed plan"):
            check(self.history, self.draft, plan + b" ", 1)

    def test_invalid_and_preview_metadata(self):
        self.draft["prerelease"] = True
        self.assertIsNone(check(self.history, self.draft, self.plan, 1)[2])
        self.draft["prerelease"] = False
        self.draft["assets"][0]["size"] += 1
        with self.assertRaisesRegex(ValueError, "Incorrect asset"):
            check(self.history, self.draft, self.plan, 1)
        self.draft["assets"][0]["size"] -= 1
        self.draft["tag_name"] = "v0.81-1772"
        with self.assertRaisesRegex(ValueError, "Inconsistent update code"):
            check(self.history, self.draft, self.plan, 1)
        with self.assertRaisesRegex(ValueError, "at least nine"):
            projected(self.history[:8], self.draft)


if __name__ == "__main__":
    unittest.main()
