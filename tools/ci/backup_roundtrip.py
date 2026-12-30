#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Round-trip real ZIPs on a disposable Android 15 AVD with DocumentsUI and M23Activity."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from zipfile import ZipFile

APP = "seesea.ime"
BASE = "org.fcitx.fcitx5.android"
DOWNLOAD = "/sdcard/Download/Seesea"
MODE = "language-page-keyboards"
LAYOUT = "compact-keyboard"
GEOMETRY = "tablet-ime-layout"
DEFAULT = "default"
PICK = ("主题、键帽、字体与背景", "剪贴板设置", "键盘与候选设置", "按键自定义", "工具栏设置", "应用与服务设置")


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def check_learning_files(archive):
    """Validate the exported references, including an empty learning database."""
    def read(name, columns):
        records = {}
        for line in archive.read("entries/user-ranking/" + name + ".tsv").decode("utf-8").split("\n"):
            if not line:
                continue
            fields = line.split("\t")
            key = tuple(fields[:2])
            require(len(fields) == columns and all(key) and key not in records, "Malformed " + name)
            records[key] = fields[2:]
        return records

    usage = read("usage", 4)
    taps = read("selections", 5)
    passes = read("skips", 4)
    for key, (count, used, at) in taps.items():
        require(key in usage and usage[key][1] == used and 0 < int(count) <= 255 and int(at) >= 0,
                "Orphaned or invalid candidate selection")
    require(all(int(n) > 0 and int(at) >= 0 for n, at in passes.values()), "Invalid skip count")
    return len(usage), len(taps), len(passes)


class Device:
    def __init__(self, args):
        require(re.fullmatch(r"emulator-\d+", args.serial) and args.disposable,
                "Use --disposable with an emulator serial only. The test resets Seesea on that AVD.")
        self.adb = [args.adb, "-s", args.serial]
        self.out = args.out
        self.appearance = {}
        require(self.shell("getprop ro.kernel.qemu") == "1", "Not an AVD")
        require(self.run("emu", "avd", "name").splitlines()[0] == args.avd, "Wrong AVD")
        require(self.shell("getprop ro.build.version.sdk") == "35", "Android 15 required")
        require(self.shell("pm path org.fcitx.v058fixture").startswith("package:"), "Install the M23 text fixture")
        require(self.shell("pm path seesea.ime").startswith("package:"), "Missing release APK")
        self.out.mkdir(parents=True, exist_ok=True)

    def run(self, *cmd):
        return subprocess.check_output([*self.adb, *map(str, cmd)], timeout=60).decode("utf-8").strip()

    def shell(self, line, wait=0):
        result = self.run("shell", line)
        if wait:
            time.sleep(wait)
        return result

    def screen(self, name):
        data = subprocess.check_output([*self.adb, "exec-out", "screencap", "-p"], timeout=30)
        (self.out / (name + ".png")).write_bytes(data)

    def read(self):
        for _ in range(3):
            try:
                raw = self.shell("uiautomator dump /data/local/tmp/seesea-prefs.xml >/dev/null && cat /data/local/tmp/seesea-prefs.xml")
            except subprocess.CalledProcessError:
                raw = ""
            if raw.startswith("<?xml"):
                self.nodes = list(ET.fromstring(raw).iter("node"))
                return
            time.sleep(.6)
        raise RuntimeError("No UI hierarchy")

    def find(self, text):
        return [n for n in self.nodes if text in (n.get("text"), n.get("content-desc"))]

    def need(self, text):
        for _ in range(3):
            if self.find(text):
                return self.find(text)[0]
            self.read()
        raise RuntimeError("Missing control " + text)

    def tap(self, node, wait=.8):
        l, t, r, b = map(int, re.findall(r"\d+", node.get("bounds")))
        self.shell(f"input tap {(l+r)//2} {(t+b)//2}", wait)

    def choose(self, text, wait=.8):
        self.tap(self.need(text), wait)
        self.read()

    def page(self, text):
        self.shell(f"am start -W -f 0x10008000 -n {APP}/{BASE}.ui.main.MainActivity", 1.25)
        self.read()
        if self.find("我不需要"):
            self.choose("我不需要")
        self.choose(text)

    def names(self):
        return set(self.shell(f"ls -1 {DOWNLOAD} 2>/dev/null || true").splitlines())

    def collect(self, label, previous, prefix):
        for _ in range(45):
            files = [f for f in self.names() - previous if f.startswith(prefix) and f.endswith(".zip")]
            if len(files) == 1:
                name = files[0]
                require(re.fullmatch(r"[\w.:() -]+\.zip", name), "Unexpected archive name")
                path = self.out / (label + ".zip")
                self.run("pull", f"{DOWNLOAD}/{name}", path)
                with ZipFile(path) as z:
                    require(z.testzip() is None, "Invalid ZIP")
                    check_learning_files(z)
                    prefs = json.loads(z.read("entries/preferences/values.json"))["entries"]
                    self.appearance[label] = json.loads(z.read("entries/appearance/appearance.json"))
                    require(not {"toolbarBlur", "toolbarBlurDefault", "toolbarBlurByTheme"}.intersection(self.appearance[label]),
                            "Retired panel blur settings in export")
                    require(not {"entries/config/profile", "entries/pinyin-config/sp.dat"}.intersection(z.namelist()),
                            "Legacy device profile in export")
                    require(all(k["key"] not in ("custom_dir", "last_run", "last_write_error", "vivo_keypress_workaround",
                                                  "keyboard_long_press_delay") for k in prefs),
                            "Local-only or retired fields leaked")
                    values = {(k["store"], k["key"]): k["value"] for k in prefs}
                    require(len(values) == len(prefs), "Duplicate settings")
                    print(label, len(prefs), "preferences", flush=True)
                    return name, values
            time.sleep(1)
        raise RuntimeError("Missing " + label)

    def fresh(self):
        previous = self.names()
        self.shell("input keyevent 82")
        require(self.shell(f"pm clear {APP}") == "Success", "Unable to reset test app")
        self.shell(f"cmd locale set-app-locales {APP} --user 0 --locales zh-CN; ime enable {APP}/{BASE}.input.FcitxInputMethodService; ime set {APP}/{BASE}.input.FcitxInputMethodService; input keyevent 82")
        self.page("备份与恢复")
        return self.collect("scheduled", previous, "fcitx5-auto-")

    def export(self, label):
        previous = self.names()
        self.page("备份与恢复")
        if label in ("custom", "changed"):
            self.choose("频率")
            self.choose("每月" if label == "custom" else "每天")
        if label in ("restored", "default-restored"):
            self.need("每月" if label == "restored" else "每周")
        self.choose("导出使用者资料", 2)
        save = next((n for n in self.nodes if n.get("text") in ("SAVE", "保存", "Save")), None)
        require(save is not None, "Save location did not open")
        self.tap(save, 1.7)
        return self.collect(label, previous, "fcitx5-user-data_")

    def restore(self, name, label):
        self.page("备份与恢复")
        self.choose("导入使用者资料", 1.5)
        for _ in range(14):
            if self.find(name):
                break
            self.shell("input swipe 511 2010 511 690 350", .7)
            self.read()
        self.choose(name, 1.8)
        self.need("恢复所选")
        for text in PICK:
            node = self.need(text)
            if node.get("checked") != "true":
                self.tap(node, .14)
        self.read()
        require(all(self.need(t).get("checked") == "true" for t in PICK), "Incomplete selection")
        self.screen(label + "-selected")
        self.tap(self.need("恢复所选"), 4)
        self.read()
        self.screen(label + "-result")
        require(not self.find("恢复所选"), "Restore did not finish")
        self.shell(f"am force-stop {APP}", .6)

    def translation_order(self, side, before, after=None):
        self.page("翻译")
        if side == "pill":
            self.choose("药丸中的语言")
            require(not self.find("确定"), "Pill changes should apply immediately")
        else:
            field = next(n for n in self.nodes if n.get("resource-id") == f"{APP}:id/hy_{side}")
            self.tap(field)
            self.read()
            self.need("原文语言" if side == "from" else "译为")
        require(not self.find("恢复默认"), "Removed language reset action still visible")

        def handles():
            return [n for n in self.nodes if n.get("content-desc", "").endswith(" · 拖动排序")]

        def check(expected):
            labels = [n.get("content-desc").split(" · ")[0] for n in handles()]
            require(labels[:len(expected)] == expected, f"Translation order differs: {labels}")

        check(before)
        if after:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", handles()[0].get("bounds")))
            x, y = (x1+x2)//2, (y1+y2)//2
            # ItemTouchHelper requires the dragged row to move beyond its neighbour.
            self.shell(f"input swipe {x} {y} {x} {y + (y2 - y1) * 4 // 3} 650", 1)
            self.read()
            if side == "pill":
                self.choose("韩语")
            check(after)
        self.shell("input keyevent 4", .6)

    def tone(self, name, change=True):
        self.page("按键与反馈")
        if change:
            self.choose("按键音色")
            self.choose(name, .5)
            if not self.find("数字行"):
                self.shell("input keyevent 4", .7)
                self.read()
            self.choose("数字行", .45)
        self.need(name)
        self.screen("tone-" + name)

    def layouts(self, change=True):
        self.page("语言与键盘")
        if change:
            if not self.find("小鹤双拼"):
                self.choose("添加键盘")
                self.choose("小鹤双拼")
                self.page("语言与键盘")
            self.choose("小鹤双拼")
            self.choose("单手键盘")
            self.choose("靠右")
            self.choose("悬浮键盘")
        require(self.need("悬浮键盘").get("checked") == "true", "Floating layout not selected")
        self.screen("layout" if change else "layout-restored")

    def editor(self):
        ime = f"{APP}/{BASE}.input.FcitxInputMethodService"
        self.shell(f"ime enable {ime}; ime set {ime}", .7)
        require(self.shell("settings get secure default_input_method") == ime, "Wrong IME")
        self.shell("am start -W -n org.fcitx.v058fixture/.M23Activity; sleep 1; input tap 224 292", 1.9)
        require(f"mCurId={ime}" in self.shell("dumpsys input_method"), "Fixture is using a different IME")
        self.read()
        return [n for n in self.nodes if n.get("package") == APP]

    def rect(self):
        dump = self.shell("dumpsys input")
        for line in dump.splitlines():
            if "InputMethod" not in line or "touchableRegion" not in line:
                continue
            shapes = re.findall(r"\[(-?\d+),\s*(-?\d+)\]\[(-?\d+),\s*(-?\d+)\]", line.split("touchableRegion")[1])
            for shape in shapes:
                l, t, r, b = map(int, shape)
                if r - l > 260 and b - t > 260 and (l > 0 or r < 1080):
                    # dumpsys input reports panel pixels. "input swipe" uses logical display
                    # coordinates, which may include an override and letterboxing.
                    viewport = re.search(
                        r"Viewport INTERNAL: displayId=0, [^\n]*?logicalFrame=\[0, 0, (\d+), (\d+)\], "
                        r"physicalFrame=\[(\d+), (\d+), (\d+), (\d+)\][^\n]*?isActive=\[1\]", dump)
                    if viewport:
                        width, height, x, y, right, bottom = map(int, viewport.groups())
                        sx, sy = width / (right - x), height / (bottom - y)
                        return round((l-x)*sx), round((t-y)*sy), round((r-x)*sx), round((b-y)*sy)
                    return l, t, r, b
        raise RuntimeError("Floating IME touch bounds not found")

    def resize(self):
        self.editor()
        self.screen("floating-before")
        l, t, r, b = self.rect()
        def drag(x, y, dx, dy):
            self.shell(f"input swipe {x} {y} {x+dx} {y+dy} 620", .75)
            return self.rect()
        # Move only the centre, then resize with the top-right corner.
        moved = drag((l+r)//2, b-48, -42, -195)
        require(moved[1] < t-100 and moved[2]-moved[0] == r-l, "Grip must move without resizing")
        l, t, r, b = moved
        small = drag(r-12, t+12, -172, 84)
        self.screen("floating-smaller")
        require(small[2]-small[0] < r-l-95 and small[3]-small[1] < b-t-35, "Corner did not shrink both axes")
        large = drag(small[2]-12, small[1]+12, 76, -48)
        require(large[2] > small[2]+45 and large[1] < small[1]-24, "Corner did not enlarge both axes")
        self.screen("floating-larger")
        self.page("语言与键盘")
        self.choose("锁定悬浮尺寸")
        self.editor()
        current = self.rect()
        require(max(abs(a-b) for a, b in zip(current, large)) <= 5, "Reopening changed size")
        l, t, r, b = current
        # The upper-right toolbar control hides the keyboard when not resizing.
        # Use the unoccupied lower corner for the lock check.
        locked = drag(r-12, b-12, -120, -90)
        require(locked == current, "Locked size was changed")
        self.shell("input keyevent 4", .5)
        print("phone bounds", moved, small, large, locked, flush=True)
        return current


def diff(reference, actual, label):
    keys = sorted(k for k in set(reference) | set(actual) if reference.get(k) != actual.get(k))
    require(not keys, f"{label} mismatched keys {keys[:12]}")


def test(d):
    auto_name, scheduled = d.fresh()
    _, original = d.export("defaults")
    diff(original, scheduled, "manual vs scheduled")
    diff(d.appearance["defaults"], d.appearance["scheduled"], "manual vs scheduled appearance")
    require("key_sound" in json.loads(original["portable-defaults", DEFAULT]), "Missing implicit theme tone")
    original_order = ["简体中文", "英语", "日语"]
    swapped = ["英语", "简体中文", "日语"]
    pill = original_order + ["法语", "德语", "俄语", "韩语"]
    short_pill = swapped + ["法语", "德语", "俄语"]
    d.translation_order("pill", pill, short_pill)
    d.translation_order("to", original_order, swapped)
    d.tone("软弹")
    d.layouts()
    rect = d.resize()
    name, captured = d.export("custom")
    order_key = ("hy-languages", "editor.order")
    require(captured["hy-languages", "order"] == "en,zh,ja,fr,de,ru", "Pill changes missing from backup")
    require(captured[order_key].startswith("en,zh,ja,"), "Editor order missing from backup")
    require(captured[DEFAULT, "key_sound"] not in ("", "system", "adelie"), "Sound not saved")
    require(captured[DEFAULT, "keyboard_number_row"] == "true", "Number row not saved")
    require(captured[MODE, "current"] == "sp_xiaohe" and "sp_xiaohe" in captured[MODE, "enabled"], "Input mode lost")
    require(captured[LAYOUT, "mode"] == "FLOATING" and captured[LAYOUT, "side"] == "RIGHT", "Layout not saved")
    require(captured[LAYOUT, "lock-size"] == "true", "Size lock not saved")
    require(captured["auto-export", "period"] == "MONTHLY", "Schedule not saved")
    prefix = "profile-v1/floating/portrait/"
    require(all(int(captured[GEOMETRY, prefix + key]) > 0 for key in ("width-dp", "keys-height-dp")), "Dimensions not saved")
    d.tone("阿德利企鹅")
    d.translation_order("pill", short_pill, pill)
    d.translation_order("from", swapped, original_order)
    d.page("语言与键盘")
    d.choose("锁定悬浮尺寸")
    d.choose("全尺寸键盘")
    d.choose("拼音（九键）")
    _, altered = d.export("changed")
    require(altered[order_key].startswith("zh,en,ja,"), "Editor order mutation did not take")
    require(altered["auto-export", "period"] == "DAILY" and altered[DEFAULT, "key_sound"] == "adelie"
            and altered[MODE, "current"] == "pinyin_9"
            and altered[LAYOUT, "mode"] == "FULL", "Mutation did not take")
    d.restore(name, "manual")
    d.translation_order("pill", short_pill)
    d.translation_order("from", swapped)
    d.translation_order("to", swapped)
    d.tone("软弹", False)
    d.layouts(False)
    d.editor()
    require(max(abs(a-b) for a, b in zip(d.rect(), rect)) <= 5, "Restored visible keyboard differs")
    d.shell("input keyevent 4", .5)
    _, restored = d.export("restored")
    diff(captured, restored, "manual restore")
    diff(d.appearance["custom"], d.appearance["restored"], "manual appearance")
    d.restore(auto_name, "auto")
    d.translation_order("pill", pill)
    d.translation_order("to", original_order)
    d.tone("阿德利企鹅" if original.get((DEFAULT, "penguin_theme_enabled")) == "true" else "系统键音", False)
    _, defaults = d.export("default-restored")
    diff(original, defaults, "auto restore")
    diff(d.appearance["defaults"], d.appearance["default-restored"], "scheduled appearance")
    report = dict(manual=len(captured), scheduled=len(scheduled), bounds=rect, differences=0,
                  appearance="matched", automatic_period="restored", ime=APP,
                  editor_languages=len(captured[order_key].split(",")),
                  pill_languages=len(captured["hy-languages", "order"].split(",")),
                  reset_keys=sum(len(json.loads(v)) for (scope, _), v in original.items() if scope == "portable-defaults"))
    (d.out / "result.json").write_text(json.dumps(report), encoding="utf-8")
    print("PASS", report)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", default="seesea35_google")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--disposable", action="store_true", help="Reset Seesea in this throwaway emulator")
    device = Device(parser.parse_args())
    try:
        test(device)
    except Exception:
        device.screen("failure")
        raise
