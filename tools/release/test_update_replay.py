"""End-to-end local replay tests, with no release credentials or network."""
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

from update_plan import build, verify_patch, fits_plan


class ReplayTest(unittest.TestCase):
    def test_old_client_limits(self):
        info = dict(hashes=['0' * 64] * 2048, deltas=[])
        self.assertFalse(fits_plan(info, dict(hashes=['1' * 64] * 1900)))
        self.assertTrue(fits_plan(info, dict(hashes=['1' * 64] * 100)))
        info['deltas'] = [{}] * 8
        self.assertFalse(fits_plan(info, {}))

    def test_rebuild_and_fallback(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            old, new, other = [root / name for name in ("base.apk", "current.apk", "other.apk")]
            # Avoid a compressible fixture passing the incremental size gate by accident.
            model = b"".join(hashlib.sha256(str(i).encode()).digest() for i in range(4096))
            for apk, asset in [(old, model), (new, model), (other, model[::-1])]:
                with ZipFile(apk, "w") as z:
                    z.writestr("assets/model", asset)
                    z.writestr("classes.dex", apk.name)
            output = root / "plan"
            build(new, [old, other, old, new], output, [])
            plan = json.loads(next(output.glob("*.json")).read_bytes())
            self.assertEqual(len(plan["deltas"]), 1)
            delta = next(output.glob("*.delta"))
            self.assertEqual(plan["deltas"][0]["base"], hashlib.sha256(old.read_bytes()).hexdigest())
            self.assertEqual(plan["hashes"], [hashlib.sha256(new.read_bytes()).hexdigest()])
            verify_patch(old, delta, plan["size"], plan["target"])
            with self.assertRaises(ValueError):
                verify_patch(other, delta, plan["size"], plan["target"])
            delta.write_bytes(delta.read_bytes()[:-3])
            with self.assertRaises((EOFError, OSError, ValueError)):
                verify_patch(old, delta, plan["size"], plan["target"])


if __name__ == "__main__":
    unittest.main()
