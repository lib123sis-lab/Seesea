# SPDX-License-Identifier: LGPL-2.1-or-later
"""Run paired taps on the disposable 1080x2400 Seesea test AVD.

Start with the empty Android Settings search field focused, default test density,
portrait nine-key Chinese layout, and no preedit. This captures synthetic input
only. Review rendered results side by side, including alternatives to the leader.
"""
import argparse
from pathlib import Path
import subprocess

CASES = "manyi kuake kbky xhs sheng wodiu gan gurenbuqi chuangd zhuangx jintianwanshang jtws jintw jtwanshang zjdx zhejiangdx zgkxy hzdz hangzhoudz bhys wbzd nzgsm mgx dshzs zhrmghg erhai eh xiaomi xm qingtian zhibo nihao zhuagnxiu keyi h b".split()
# Fixed target order for manual strip and expanded-grid scoring.
RANKING = dict(zip("manyi sheng wodiu kbky xhs nihao yifanfengshun duomeinika gurenbuqi jinian xiahai kuake gan bhys jtws zjdx wbzd xiaomi jintianwanshang b h".split(),
                   "满意 生 我丢 可不可以 小红书 你好 一帆风顺 多梅尼卡 古人不欺 纪念 下海 夸克 干 不好意思 今天晚上 浙江大学 我不知道 小米 今天晚上 不 好".split(),
                   strict=True))
# Names, place names, literary references and less common characters.
RARE = {"quzhou": "衢州", "bozhou": "亳州", "leiyang": "耒阳", "pixian": "郫县",
        "taozhe": "陶喆", "jiyun": "纪昀", "xinqiji": "辛弃疾", "luzhishen": "鲁智深",
        "shuangbin": "霜鬓", "taotie": "饕餮", "wuliangye": "五粮液", "guangyin": "光阴"}
KEYS = ("abc", "def", "ghi", "jkl", "mno", "pqrs", "tuv", "wxyz")
ROWS = ("qwertyuiop", "asdfghjkl", "zxcvbnm")


def coordinates(mode, letter):
    if mode == 9:
        key = next(n for n, group in enumerate(KEYS, 1) if letter in group)
        return 266 + (key % 3) * 268, 1640 + (key // 3) * 180
    row, column = next((r, line.index(letter)) for r, line in enumerate(ROWS) if letter in line)
    return (54, 108, 216)[row] + column * 108, 1640 + 180 * row


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("out", type=Path)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", default="emulator-5586")
    panel = parser.add_mutually_exclusive_group()
    panel.add_argument("--clear-restart", action="store_true",
                       help="Start on empty 26-key layout. Stress search restart and check exact committed text.")
    panel.add_argument("--fixture-switches", action="store_true",
                       help="Start in the M23 multiline fixture on nine-key. Check corrected text after layout switches.")
    panel.add_argument("--ranking", action="store_true", help="Compare a fixed panel with known targets")
    panel.add_argument("--rare", action="store_true", help="Run the rare-character panel instead")
    parser.add_argument("--toggle-x", type=int, default=596, choices=(596, 666),
                        help="Layout key centre, varies with the toolbar theme")
    parser.add_argument("--edit-restart", action="store_true",
                        help="Alternate clean input with one and two backspace corrections on restart.")
    parser.add_argument("--memory", action="store_true", help="Sample synthetic runs every five commits")
    parser.add_argument("--restart-runs", type=int, help="Clear and retype cycles (1-100, default 5)")
    args = parser.parse_args()
    if args.memory and not (args.clear_restart or args.fixture_switches):
        parser.error("--memory requires --clear-restart or --fixture-switches")
    if args.edit_restart and not args.clear_restart:
        parser.error("--edit-restart requires --clear-restart")
    if args.restart_runs is not None and (not args.clear_restart or not 1 <= args.restart_runs <= 100):
        parser.error("--restart-runs requires --clear-restart and 1-100 cycles")
    if not args.serial.startswith("emulator-"):
        parser.error("Dedicated test emulator required")

    def adb(*cmd):
        return subprocess.check_output([args.adb, "-s", args.serial, *cmd], timeout=30)

    def shell(cmd):
        return adb("shell", cmd).decode().strip()

    def check_target():
        target = ("org.fcitx.v058fixture/" if args.fixture_switches else
                  "com.google.android.settings.intelligence.modules.search.SearchActivity")
        if (target not in shell("dumpsys window | grep mCurrentFocus")
                or "org.fcitx.fcitx5.android.debug/" not in shell("settings get secure default_input_method")):
            raise RuntimeError("Lost test editor focus or test IME")

    if (shell("getprop ro.kernel.qemu") != "1"
            or shell("wm size").splitlines()[-1] != "Physical size: 1080x2400"
            or adb("emu", "avd", "name").splitlines()[0] != b"seesea35_google"):
        parser.error("Unexpected emulator profile")
    check_target()
    args.out.mkdir(parents=True, exist_ok=False)
    def sample_memory(step):
        if not args.memory:
            return
        package = "org.fcitx.fcitx5.android.debug"
        pid = shell(f"pidof {package}")
        if not pid.isdecimal():
            raise RuntimeError("IME process changed")
        data = shell(f"dumpsys meminfo {pid}")
        keys = ("Java Heap:", "Native Heap:", "Graphics:", "Code:", "System:", "TOTAL PSS:")
        lines = [line.strip() for line in data.splitlines() if line.strip().startswith(keys)]
        if not any(line.startswith("TOTAL PSS:") for line in lines):
            raise RuntimeError("Missing process memory summary")
        with (args.out / "memory.txt").open("a", encoding="utf-8") as log:
            print(f"step={step} pid={pid}", *lines, sep="\n", file=log)

    sample_memory(0)
    if args.fixture_switches:
        # Test-only activity reports its full post-edit text and active composing span.
        pid = shell("pidof org.fcitx.v058fixture")
        if not pid.isdecimal():
            raise RuntimeError("Missing M23 process")
        for turn in range(12):
            check_target()
            mode = 9 if turn % 2 == 0 else 26
            key, target = ("nihao", "你好") if mode == 9 else ("manyi", "满意")
            wrong = turn // 2 % 3
            presses = ["input tap 780 290", "sleep 0.4"]
            if turn:
                presses.extend([f"input tap {args.toggle_x} 1460", "sleep 0.7"])
            def taps(raw):
                return ["input tap %d %d" % coordinates(mode, ch) for ch in raw]
            presses += taps(key[:-2] + "xz"[:wrong])
            presses += ["input tap 1010 1640" if mode == 9 else "input tap 1000 2000"] * wrong
            presses += taps(key[-2:])
            shell(";".join(presses + ["sleep 0.8", "input tap 210 1460", "sleep 0.65"]))
            check_target()
            state = shell(f"logcat --pid={pid} -d -s M23Fixture:I | tail -1")
            if f"text=[{target}] composing=[]" not in state:
                (args.out / f"failed-{turn}.png").write_bytes(adb("exec-out", "screencap", "-p"))
                raise RuntimeError(f"Unexpected multiline commit at {turn}, mode {mode}")
            if (turn + 1) % 5 == 0 or turn == 11:
                sample_memory(turn + 1)
            print(f"fixture {turn+1}: layout {mode}, corrected {wrong}, OK", flush=True)
        return
    if args.clear_restart:
        from xml.etree import ElementTree

        def type_word(raw):
            return ";".join("input tap %d %d" % coordinates(26, ch) for ch in raw)

        def committed(target):
            check_target()
            path = "/data/local/tmp/seesea-clear-restart.xml"
            try:
                shell(f"uiautomator dump {path}")
                tree = ElementTree.fromstring(adb("exec-out", "cat", path))
            finally:
                shell(f"rm -f {path}")
            return any(node.get("text") == target and node.get("focused") == "true"
                       for node in tree.iter("node"))

        shell(type_word("manyi") + ";sleep 2;input tap 210 1460;sleep 0.8")
        if not committed("满意"):
            raise RuntimeError("Setup failed before first clear")
        for run in range(args.restart_runs or 5):
            check_target()
            errors = run % 3 if args.edit_restart else 0
            taps = type_word("duomeini" + "xz"[:errors])
            taps += ";input tap 1000 2000" * errors
            shell("input tap 1000 220;" + taps + ";" + type_word("ka") + ";sleep 0.8")
            check_target()
            (args.out / f"restart-{run}.png").write_bytes(adb("exec-out", "screencap", "-p"))
            shell("input tap 210 1460;sleep 0.7")
            check_target()
            if not committed("多梅尼卡"):
                raise RuntimeError(f"Unexpected search result in round {run + 1}")
            if (run + 1) % 5 == 0 or run + 1 == (args.restart_runs or 5):
                sample_memory(run + 1)
            print(f"clear and commit {run + 1} OK", flush=True)
        return
    cases = RANKING if args.ranking else RARE if args.rare else CASES
    for mode in (9, 26):
        if mode == 26:
            shell(f"input tap {args.toggle_x} 1460; sleep 1")
        for raw in cases:
            check_target()
            keys = [coordinates(mode, ch) for ch in raw]
            shell(";".join(f"input tap {x} {y}" for x, y in keys) + ";sleep 0.7")
            check_target()
            (args.out / f"{mode}-{raw}.png").write_bytes(adb("exec-out", "screencap", "-p"))
            backspace = "input tap 1010 1640" if mode == 9 else "input tap 1000 2000"
            shell(";".join([backspace] * len(keys)) + ";sleep 0.35")


if __name__ == "__main__":
    main()
