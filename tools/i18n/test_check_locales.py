#!/usr/bin/env python3
"""Synthetic checks for explicitly registered string families."""
import tempfile
import unittest
from pathlib import Path

import check_locales


class LocaleFamilyRulesTest(unittest.TestCase):
    def test_nontranslatable_strings_do_not_require_localized_copies(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for locale in ("values", "values-zh-rCN"):
                (root / locale).mkdir()
            (root / "values/strings.xml").write_text(
                '<resources><string name="label">Label</string>'
                '<string name="sample" translatable="false">a b c</string>'
                '<string name="missing">Required</string></resources>', encoding="utf-8"
            )
            (root / "values-zh-rCN/strings.xml").write_text(
                '<resources><string name="label">标题</string></resources>', encoding="utf-8"
            )
            report = check_locales.check(root, False)
            self.assertEqual(["missing"], [x["key"] for x in report["locales"]["values-zh-rCN"]["missing"]])

    def test_new_modules_are_specific_and_other_modules_remain_rejected(self):
        self.assertEqual([], check_locales.naming_problems("i18n_entities_example"))
        self.assertEqual([], check_locales.naming_problems("i18n_personal_example"))
        self.assertTrue(check_locales.naming_problems("i18n_unregistered_example"))

    def test_registered_files_reject_other_families(self):
        with tempfile.TemporaryDirectory(prefix="i18n-families-") as temp:
            for filename, key in (
                ("strings_i18n_entities.xml", "i18n_entities_example"),
                ("strings_i18n_personal_dict.xml", "i18n_personal_example"),
                ("strings_i18n_ninekey_pack.xml", "i18n_ninekey_example"),
            ):
                path = Path(temp) / filename
                path.write_text(f'<resources>\n<string name="{key}">test</string>\n</resources>\n', encoding="utf-8")
                self.assertEqual([], check_locales.grouping_problems(path))
                path.write_text('<resources>\n<string name="i18n_settings_example">test</string>\n</resources>\n', encoding="utf-8")
                self.assertEqual("unexpected-family", check_locales.grouping_problems(path)[0]["issue"])

    def test_split_family_is_still_rejected(self):
        with tempfile.TemporaryDirectory(prefix="i18n-families-") as temp:
            path = Path(temp) / "strings_i18n_settings.xml"
            path.write_text(
                '<resources>\n<string name="i18n_settings_a">a</string>\n'
                '<string name="i18n_rime_b">b</string>\n'
                '<string name="i18n_settings_c">c</string>\n</resources>\n', encoding="utf-8"
            )
            self.assertTrue(any(issue["issue"] == "split-family" for issue in check_locales.grouping_problems(path)))


if __name__ == "__main__":
    unittest.main()
