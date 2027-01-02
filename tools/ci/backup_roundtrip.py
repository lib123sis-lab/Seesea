#!/usr/bin/env python3
# SPDX-License-Identifier: LGPL-2.1-or-later
"""Round-trip real ZIPs on a disposable Android 15 AVD with DocumentsUI and M23Activity."""
import argparse
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from zipfile import BadZipFile, ZipFile

APP = "seesea.ime"
BASE = "org.fcitx.fcitx5.android"
DOWNLOAD = "/sdcard/Download/Seesea"
ARCHIVE = "Seesea-user-data.zip"
TARGET = f"{DOWNLOAD}/{ARCHIVE}"
MODE = "language-page-keyboards"
LAYOUT = "compact-keyboard"
GEOMETRY = "tablet-ime-layout"
DEFAULT = "default"
PICK = ("键盘与工具栏", "外观与字体", "应用与剪贴板设置")


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def file_digest(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def check_pinyin_order(values, xiaohe=False):
    """Check only the fresh test profile. A user's custom order must still be restorable."""
    order = values[MODE, "order"].split(",")
    enabled = values[MODE, "enabled"].split(",")
    group = ["pinyin_9", "sp_xiaohe", "sp_ziranma", "sp_ms"]
    require("pinyin_9" in order, "Nine-key is absent from the keyboard catalog")
    start = order.index("pinyin_9")
    require(order[start:start + len(group)] == group, "Double pinyin must follow nine-key in a fresh catalog")
    require(enabled == [key for key in order if key in enabled], "Enabled list differs from catalog order")
    profiles = [key for key in enabled if key.startswith("sp_")]
    require(profiles == (["sp_xiaohe"] if xiaohe else []), "Incorrect double pinyin membership")


def check_retention(values, hours):
    saved = values.get(("typing-controls", "clipboard_hours"))
    require(saved == str(hours), f"Expected {hours} clipboard hours in ZIP, found {saved!r}")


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
        self.digests = {}
        self.avd_name = args.avd
        require(self.shell("getprop ro.kernel.qemu") == "1", "Not an AVD")
        require(self.run("emu", "avd", "name").splitlines()[0] == args.avd, "Wrong AVD")
        require(self.shell("getprop ro.build.version.sdk") == "35", "Android 15 required")
        require(self.shell("pm path org.fcitx.v058fixture").startswith("package:"), "Install the M23 text fixture")
        require(self.shell("pm path seesea.ime").startswith("package:"), "Missing release APK")
        self.out.mkdir(parents=True, exist_ok=True)
        self._scratch = TemporaryDirectory(prefix="seesea-roundtrip-")
        self.snapshots = Path(self._scratch.name)

    def run(self, *cmd):
        return subprocess.check_output([*self.adb, *map(str, cmd)], timeout=60).decode("utf-8").strip()

    def shell(self, line, wait=0):
        try:
            result = self.run("shell", line)
        except subprocess.CalledProcessError:
            # ADB can briefly reconnect under load. Never replay a tap or a write.
            if line not in {"dumpsys input", "dumpsys input_method"}:
                raise
            self.run("wait-for-device")
            require(self.run("emu", "avd", "name").splitlines()[0] == self.avd_name, "AVD changed")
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
        # The notification prompt can arrive between the launch and the
        # first usable accessibility root. Only dismiss it by its exact label.
        for _ in range(6):
            self.read()
            if self.find("我不需要"):
                self.tap(self.need("我不需要"))
            elif self.find(text):
                self.choose(text)
                return
        raise RuntimeError("Missing settings entry " + text)

    def names(self):
        return set(self.shell(f"ls -1 {DOWNLOAD} 2>/dev/null || true").splitlines())

    def digest(self):
        result = self.shell(f"if [ -f {TARGET} ]; then sha256sum {TARGET}; fi")
        if not result:
            return None
        value = result.split()[0]
        require(re.fullmatch(r"[0-9a-f]{64}", value), "Could not hash the backup")
        return value

    def cleanup(self):
        # The constructor enforces a disposable AVD. Never glob the shared
        # directory or unlink a document that changed after we verified it.
        try:
            if self.digests and self.digest() in self.digests.values():
                self.shell(f"rm -f {TARGET}")
        finally:
            try:
                self.shell("rm -f /data/local/tmp/seesea-prefs.xml")
            finally:
                self._scratch.cleanup()

    def collect(self, label, previous):
        path = self.snapshots / (label + ".zip")
        for _ in range(45):
            current = self.digest()
            if current and current != previous:
                self.run("pull", TARGET, path)
                # The provider can expose the destination before the ZIP is closed.
                if file_digest(path) == current == self.digest():
                    try:
                        archive = ZipFile(path)
                        break
                    except BadZipFile:
                        pass
            time.sleep(1)
        else:
            raise RuntimeError(f"No complete update of {ARCHIVE} for {label}")
        with archive as z:
            copies = {n for n in self.names() if re.fullmatch(r"Seesea-user-data(?: ?\(\d+\))?\.zip", n)}
            require(copies == {ARCHIVE}, "Backup was duplicated or renamed")
            require(z.testzip() is None and "delta.json" not in z.namelist(), "Expected a standalone ZIP")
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
        self.digests[label] = current
        print(label, len(prefs), "preferences", current, flush=True)
        return ARCHIVE, values

    def reinstate(self, source, expected):
        # Both exports use one document. Replay a validated fixture into that same
        # file without unlinking it or changing its persisted document grant.
        path = self.snapshots / (source + ".zip")
        require(file_digest(path) == self.digests[source], "Host snapshot changed")
        require(self.digest() == self.digests[expected], "Refusing to replace an unknown backup")
        inode = self.shell(f"stat -c %i {TARGET}")
        # Windows adb treats 0x1a as EOF on standard input even with shell -T.
        # Push binary bytes, then replace only the content of the registered document.
        staging = self.shell("mktemp /data/local/tmp/seesea-roundtrip.XXXXXXXX")
        require(re.fullmatch(r"/data/local/tmp/seesea-roundtrip\.[a-zA-Z0-9]{8}", staging), "Unsafe staging path")
        try:
            self.run("push", path, staging)
            require(self.shell(f"sha256sum {staging}").split()[0] == self.digests[source], "Bad upload")
            require(self.digest() == self.digests[expected], "Destination changed")
            self.shell(f"cat {staging} > {TARGET}")
        finally:
            self.shell(f"rm -f {staging}")
        require(self.digest() == self.digests[source] and self.shell(f"stat -c %i {TARGET}") == inode,
                "Snapshot replay changed the document or lost bytes")

    def fresh(self):
        # Clearing app data can detach MediaStore ownership. A pre-existing ZIP
        # would then mask the scheduled export or force a numbered filename.
        previous = self.digest()
        require(previous is None, f"Existing {ARCHIVE} on test AVD. Use a clean disposable AVD before reset.")
        self.shell("input keyevent 82")
        require(self.shell(f"pm clear {APP}") == "Success", "Unable to reset test app")
        self.shell(f"cmd locale set-app-locales {APP} --user 0 --locales zh-CN; ime enable {APP}/{BASE}.input.FcitxInputMethodService; ime set {APP}/{BASE}.input.FcitxInputMethodService; input keyevent 82")
        self.page("备份与恢复")
        return self.collect("scheduled", previous)

    def export(self, label):
        self.page("备份与恢复")
        if label in ("custom", "changed"):
            self.choose("频率")
            self.choose("每月" if label == "custom" else "每天")
        if label in ("restored", "default-restored"):
            self.need("每月" if label == "restored" else "每周")
        previous = self.digest()
        self.choose("导出备份", 2)
        if previous:
            require(not any("documentsui" in n.get("package", "") for n in self.nodes),
                    "Existing backup unexpectedly reopened the save picker")
            return self.collect(label, previous)
        # DocumentsUI can still be preparing Downloads after the app has launched it.
        # Keep observing the same picker. Never issue the export a second time.
        for attempt in range(5):
            if attempt:
                time.sleep(.5)
                self.read()
            save = next((n for n in self.nodes if n.get("text") in ("SAVE", "保存", "Save")
                         and n.get("enabled") == "true" and "documentsui" in n.get("package", "")), None)
            if save is not None:
                break
        require(save is not None, "Save location did not open")
        require(any("documentsui" in n.get("package", "") and n.get("class") == "android.widget.EditText"
                    and n.get("text") == ARCHIVE for n in self.nodes), "Unexpected default backup name")
        self.tap(save, 1.7)
        return self.collect(label, previous)

    def restore(self, name, label, only=None):
        self.page("备份与恢复")
        self.choose("导入备份", 1.5)
        # DocumentsUI remembers the last scroll position. Visit both ends
        # without guessing a ZIP by its truncated title or deleting other runs.
        files = self.names()
        require(name in files, "Archive missing before import " + name)
        for start, end in ((2010, 690), (690, 2010)):
            last, repeats = None, 0
            for _ in range(len(files) + 3):
                if self.find(name):
                    break
                rows = tuple(n.get("text") or n.get("content-desc") for n in self.nodes
                             if "documentsui" in n.get("package", "") and
                             (n.get("text") or n.get("content-desc")))
                repeats = repeats + 1 if rows == last else 0
                if repeats >= 2:
                    break
                last = rows
                self.shell(f"input swipe 511 {start} 511 {end} 350", .7)
                self.read()
            if self.find(name):
                break
        self.choose(name, 1.8)
        self.need("恢复所选")
        allowed = set(PICK) | {"词典与词库", "学习记录与统计", "固定的剪贴板内容"}
        groups = [n for n in self.nodes if n.get("text") in allowed]
        names = {n.get("text") for n in groups}
        require(set(PICK) <= names and len(names) == len(groups), "Missing or duplicate restore group")
        require(only is None or only in names, "Missing requested restore group")
        for node in groups:
            wanted = only is None or node.get("text") == only
            if (node.get("checked") == "true") != wanted:
                self.tap(node, .14)
        self.read()
        for text in names:
            require((self.need(text).get("checked") == "true") == (only is None or text == only),
                    "Restore group selection failed: " + text)
        self.screen(label + "-selected")
        self.tap(self.need("恢复所选"), 4)
        self.read()
        self.screen(label + "-result")
        require(not self.find("恢复所选"), "Restore did not finish")
        self.shell(f"am force-stop {APP}", .6)

    def retention(self, label, before, after=None):
        """Read the amount above the slider, never a static tick with the requested text."""
        choices = (1, 3, 12, 24, 72, 168, 720)

        def bounds(node):
            return tuple(map(int, re.findall(r"-?\d+", node.get("bounds"))))

        def amount(hours):
            expected = f"{hours}小时" if hours <= 24 else f"{hours // 24}天"
            for attempt in range(3):
                if attempt:
                    self.read()
                found = [n for n in self.nodes if n.get("resource-id") == f"{APP}:id/manual_hours_value"]
                if len(found) == 1 and found[0].get("text") == expected:
                    return found[0]
            raise RuntimeError(f"Expected {expected} in clipboard retention value ({label})")

        self.page("剪贴板")
        value = amount(before)
        if after is not None:
            # Material may expose only a virtual thumb. Its bounds do not span the track.
            # The title and current amount share the slider's horizontal insets.
            left, _, _, top = bounds(self.need("剪贴板记录保留期限"))
            _, _, right, value_bottom = bounds(value)
            top = max(top, value_bottom)
            bottom = bounds(self.need("到期自动清除，已固定的内容除外。"))[1]
            require(right > left and bottom > top, "Incomplete retention controls")
            x = round(left + (right-left) * (choices.index(after) + .5) / len(choices))
            # With no exposed slider node, its 48 dp track row is followed by one row of ticks.
            y = top + (bottom-top) // 3
            for node in self.nodes:
                if (node.get("resource-id") == f"{APP}:id/manual_hours" or
                        node.get("class") == "android.widget.SeekBar"):
                    _, t, _, b = bounds(node)
                    if top < (t+b)//2 < bottom:
                        y = (t+b)//2
                        break
            self.shell(f"input tap {x} {y}", .8)
            self.read()
            amount(after)
            self.shell("input keyevent 4", .5)
            self.page("剪贴板")
            amount(after)
        self.screen("retention-" + label)
        print("clipboard retention", label, after if after is not None else before, "hours", flush=True)

    def translation_order(self, side, before, after=None):
        self.page("翻译")
        require(not self.find("药丸中的语言"), "Separate pill selector is obsolete")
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
            if not self.find("拼音（小鹤双拼）"):
                self.choose("添加键盘")
                self.choose("拼音（小鹤双拼）")
                self.page("语言与键盘")
            self.choose("拼音（小鹤双拼）")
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
        # Keep the gesture inside the resize edge on low-density AVDs.
        # At 210 dpi a 12 px inset can hit the toolbar hide button instead.
        inset = 4
        small = drag(r-inset, t+inset, -172, 84)
        self.screen("floating-smaller")
        require(small[2]-small[0] < r-l-95 and small[3]-small[1] < b-t-35, "Corner did not shrink both axes")
        large = drag(small[2]-inset, small[1]+inset, 76, -48)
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
        locked = drag(r-inset, b-inset, -120, -90)
        require(locked == current, "Locked size was changed")
        self.shell("input keyevent 4", .5)
        print("phone bounds", moved, small, large, locked, flush=True)
        return current


def diff(reference, actual, label):
    keys = sorted(k for k in set(reference) | set(actual) if reference.get(k) != actual.get(k))
    require(not keys, f"{label} mismatched keys {keys[:12]}")


def test(d, clipboard_retention=False):
    auto_name, scheduled = d.fresh()
    _, original = d.export("defaults")
    diff(original, scheduled, "manual vs scheduled")
    check_pinyin_order(original)
    if clipboard_retention:
        check_retention(original, 1)
        check_retention(scheduled, 1)
    diff(d.appearance["defaults"], d.appearance["scheduled"], "manual vs scheduled appearance")
    require("key_sound" in json.loads(original["portable-defaults", DEFAULT]), "Missing implicit theme tone")
    original_order = ["简体中文", "英语", "日语"]
    swapped = ["英语", "简体中文", "日语"]
    d.translation_order("to", original_order, swapped)
    d.tone("软弹")
    d.layouts()
    rect = d.resize()
    if clipboard_retention:
        d.retention("custom", 1, 168)
    name, captured = d.export("custom")
    if clipboard_retention:
        check_retention(captured, 168)
    check_pinyin_order(captured, xiaohe=True)
    order_key = ("hy-languages", "editor.order")
    require(("hy-languages", "order") not in captured and ("hy-languages", "enabled") not in captured,
            "Duplicate pill language settings exported")
    require(len(set(captured[order_key].split(","))) == 42, "Missing shared translation languages")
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
    d.translation_order("from", swapped, original_order)
    d.page("语言与键盘")
    d.choose("锁定悬浮尺寸")
    d.choose("全尺寸键盘")
    d.choose("拼音（九键）")
    if clipboard_retention:
        d.retention("changed", 168, 72)
    _, altered = d.export("changed")
    if clipboard_retention:
        check_retention(altered, 72)
    require(altered[order_key].startswith("zh,en,ja,"), "Editor order mutation did not take")
    require(altered["auto-export", "period"] == "DAILY" and altered[DEFAULT, "key_sound"] == "adelie"
            and altered[MODE, "current"] == "pinyin_9"
            and altered[LAYOUT, "mode"] == "FULL", "Mutation did not take")
    d.reinstate("custom", "changed")
    if clipboard_retention:
        d.restore(name, "settings-only", only="应用与剪贴板设置")
        _, partial = d.export("partial")
        check_retention(partial, 168)
        require(partial[order_key] == captured[order_key] and partial["auto-export", "period"] == "MONTHLY",
                "App settings group was incomplete")
        require(partial[MODE, "current"] == "pinyin_9" and partial[LAYOUT, "mode"] == "FULL",
                "Unselected keyboard group changed")
        d.reinstate("custom", "partial")
    d.restore(name, "manual")
    if clipboard_retention:
        d.retention("restored", 168)
    d.translation_order("from", swapped)
    d.translation_order("to", swapped)
    d.tone("软弹", False)
    d.layouts(False)
    d.editor()
    require(max(abs(a-b) for a, b in zip(d.rect(), rect)) <= 5, "Restored visible keyboard differs")
    d.shell("input keyevent 4", .5)
    _, restored = d.export("restored")
    if clipboard_retention:
        check_retention(restored, 168)
    diff(captured, restored, "manual restore")
    diff(d.appearance["custom"], d.appearance["restored"], "manual appearance")
    d.reinstate("scheduled", "restored")
    d.restore(auto_name, "auto")
    if clipboard_retention:
        d.retention("default-restored", 1)
    d.translation_order("to", original_order)
    d.tone("阿德利企鹅" if original.get((DEFAULT, "penguin_theme_enabled")) == "true" else "系统键音", False)
    _, defaults = d.export("default-restored")
    if clipboard_retention:
        check_retention(defaults, 1)
    diff(original, defaults, "auto restore")
    diff(d.appearance["defaults"], d.appearance["default-restored"], "scheduled appearance")
    report = dict(manual=len(captured), scheduled=len(scheduled), bounds=rect, differences=0,
                  archive=ARCHIVE, archive_sha256=d.digests,
                  appearance="matched", automatic_period="restored", ime=APP,
                  editor_languages=len(captured[order_key].split(",")),
                  reset_keys=sum(len(json.loads(v)) for (scope, _), v in original.items() if scope == "portable-defaults"))
    if clipboard_retention:
        report["clipboard_retention_hours"] = {
            label: int(values["typing-controls", "clipboard_hours"])
            for label, values in (("scheduled", scheduled), ("defaults", original), ("custom", captured),
                                  ("changed", altered), ("restored", restored), ("default-restored", defaults))
        }
    (d.out / "result.json").write_text(json.dumps(report), encoding="utf-8")
    print("PASS", report)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", default="seesea35_google")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--disposable", action="store_true", help="Reset Seesea in this throwaway emulator")
    parser.add_argument("--clipboard-retention", action="store_true",
                        help="Check the seven-position clipboard slider and exported retention hours")
    args = parser.parse_args()
    device = Device(args)
    try:
        test(device, clipboard_retention=args.clipboard_retention)
    except Exception:
        device.screen("failure")
        raise
    finally:
        device.cleanup()
