#!/usr/bin/env python3
"""Run the real public-metadata search matcher without an Android runtime."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
with tempfile.TemporaryDirectory(prefix='fcitx-settings-search-') as output:
    subprocess.run(['javac', '-d', output,
                    str(ROOT/'app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/search/SettingsSearchMatcher.java'),
                    str(ROOT/'app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/search/SettingsSectionPolicy.java'),
                    str(ROOT/'tests/settings/SettingsSearchMatcherTest.java'),
                    str(ROOT/'tests/settings/SettingsSectionPolicyTest.java')], check=True)
    subprocess.run(['java', '-cp', output, 'SettingsSearchMatcherTest'], check=True)
    subprocess.run(['java', '-cp', output, 'SettingsSectionPolicyTest'], check=True)
