# SPDX-License-Identifier: LGPL-2.1-or-later
import hashlib
import json
import unittest
from unittest.mock import patch

from check_update_capacity import check, encode, projected, verify_deployment, LEGACY, COMPACT, REPO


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

    def test_next_entry_budget_counts_exactly_nine_existing_releases(self):
        report, listing, _ = check(self.history, self.draft, self.plan, 1)
        public = json.loads(listing)
        capacity = report["next_release_max_json_bytes"]
        candidate = dict(public[0], tag_name="v0.82-1782", body="")
        candidate["body"] = "x" * (capacity - len(encode(candidate)))
        self.assertEqual(LEGACY - report["reserve"], len(encode(projected(public, candidate))))
        candidate["body"] += "海"
        self.assertEqual(LEGACY - report["reserve"] + 3, len(encode(projected(public, candidate))))
        draft_body_size = len(encode(self.draft["body"])) - 2
        self.assertEqual(draft_body_size + LEGACY - len(listing) - report["reserve"],
                         report["max_draft_body_json_bytes"])

    def test_live_response_counts_wire_bytes_and_rejects_unauthenticated_feed(self):
        _, listing, _ = check(self.history, self.draft, self.plan, 1)
        args = self.draft["tag_name"], self.plan, b"invalid", 1
        with self.assertRaisesRegex(ValueError, "Live listing"):
            verify_deployment(listing.ljust(LEGACY+1), *args)
        with self.assertRaisesRegex(ValueError, "Unexpected update signer"):
            verify_deployment(listing, *args)
        with self.assertRaisesRegex(ValueError, "Expected public release"):
            verify_deployment(listing, "v0.82", *args[1:])

    def test_published_signature_domain_content_and_time(self):
        import base64
        from datetime import datetime, timedelta, timezone
        try:
            from cryptography import x509
            from cryptography.hazmat.primitives import hashes, serialization
            from cryptography.hazmat.primitives.asymmetric import padding, rsa
        except ImportError:
            self.skipTest("Python cryptography is required for deployment verification")
        key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "Unit Test")])
        now = datetime.now(timezone.utc)
        der = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
               .serial_number(1).not_valid_before(now - timedelta(days=1)).not_valid_after(now + timedelta(days=1))
               .sign(key, hashes.SHA256()).public_bytes(serialization.Encoding.DER))

        def sign(kind, payload):
            signature = key.sign(kind + payload, padding.PKCS1v15(), hashes.SHA256())
            return b"\n".join((base64.b64encode(der), base64.b64encode(signature), payload))

        plan = sign(b"Seesea-update-v1\n", self.plan.split(b"\n", 2)[2])
        self.install_plan(plan)
        tag = self.draft["tag_name"]
        _, listing, payload = check(self.history, self.draft, plan, 1000)
        feed = sign(b"Seesea-release-v1\n", payload)
        with patch("check_update_capacity.SIGNER", hashlib.sha256(der).hexdigest()):
            report = verify_deployment(listing, tag, plan, feed, 1000)
            self.assertEqual(report["digest"], "sha256:" + self.target)
            for bad in (feed + b" ", sign(b"Seesea-update-v1\n", payload)):
                with self.assertRaisesRegex(ValueError, "Invalid update signature"):
                    verify_deployment(listing, tag, plan, bad, 1000)
            other = sign(b"Seesea-release-v1\n", payload.replace(b"1762", b"1763"))
            with self.assertRaisesRegex(ValueError, "differs"):
                verify_deployment(listing, tag, plan, other, 1000)
            with self.assertRaisesRegex(ValueError, "Stale"):
                verify_deployment(listing, tag, plan, feed, 31 * 86400000)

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
