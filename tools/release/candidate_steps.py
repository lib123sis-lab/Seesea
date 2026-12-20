"""Per-key Seesea candidate replay. See candidate_steps.md. Python 3.10+, standard library."""
import argparse
import hashlib
import html
import json
from pathlib import Path
import re
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

CASES = {
    "jinjinyouwei": "津津有味", "jjyw": "津津有味", "changjuekuiqian": "常觉亏欠",
    "jiangnaizhihe": "将奈之何", "changjue": "猖獗", "wbmb": "我不明白",
    "wodenghuiergeinidadianhua": "我等会儿给你打电话",
    "shanghhq": "上海虹桥", "nanjnz": "南京南站", "beijnz": "北京南站",
}
KEYS = {key: (x + i * 108, y) for row, x, y in (
    ("qwertyuiop", 54, 1640), ("asdfghjkl", 108, 1824), ("zxcvbnm", 216, 1998)
) for i, key in enumerate(row)}
FIXTURE = "org.fcitx.v058fixture"
IME = "seesea.ime"


def limit(code, step):
    if code == "jinjinyouwei" and 7 <= step <= 9:
        return 2
    if (code == "jinjinyouwei" and step >= 10) or step == len(code):
        return 1
    return None


def parse_row(raw):
    """Only accept the horizontal adapter's indexed descriptions, in screen order."""
    start = raw.find("<hierarchy")
    if start < 0:
        return None
    try:
        root = ET.fromstring(raw[start:raw.index("</hierarchy>", start) + 12])
    except (ValueError, ET.ParseError):
        return None
    cells = []
    for node in root.iter("node"):
        if node.get("package") != IME:
            continue
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if not bounds:
            continue
        x, top, right, bottom = map(int, bounds.groups())
        if not (top <= 1464 < bottom and 0 <= x < right <= 1080):
            continue
        match = re.fullmatch(r"(\S+) (\d+)/(\d+)", node.get("content-desc", ""))
        if not match and re.search(r"\d+/\d+$", node.get("content-desc", "")):
            return None
        if match:
            text, rank, total = match.groups()
            cells.append((x, int(rank), int(total), text))
    cells.sort()
    if not cells or len({c[2] for c in cells}) != 1 or cells[0][2] < len(cells):
        return None
    if any(cell[1] != i for i, cell in enumerate(cells, 1)):
        return None
    return [cell[3] for cell in cells]


def score(code, rows):
    if len(rows) != len(code):
        raise ValueError("Incomplete sequence: " + code)
    target = CASES[code]
    previous = None
    results = []
    for i, row in enumerate(rows, 1):
        if row is not None and (not isinstance(row, list) or
                any(not isinstance(x, str) or not x.strip() for x in row)):
            raise ValueError("Invalid candidate row")
        rank = row.index(target) + 1 if row and target in row else None
        threshold = limit(code, i)
        flags = []
        if row is None:
            flags.append("UNKNOWN")
        else:
            if previous and not rank:
                flags.append("DISAPPEARED")
            elif previous and rank > previous:
                flags.append("REGRESSED")
            if threshold and (not rank or rank > threshold):
                flags.append("MISS")
        results.append(dict(prefix=code[:i], first=row[0] if row else None, rank=rank,
                            limit=threshold, flags=flags))
        previous = rank
    return results


def digest(data):
    return hashlib.sha256(data).hexdigest()


def write_json(path, obj):
    path.write_text(json.dumps(obj, ensure_ascii=False, indent=2), encoding="utf-8")


def capture(args):
    if not re.fullmatch(r"emulator-\d+", args.serial):
        raise ValueError("Emulators only")
    if not 0.05 <= args.delay <= 10:
        raise ValueError("Set --delay between 0.05 and 10 seconds")
    codes = args.case or list(CASES)
    if len(set(codes)) != len(codes):
        raise ValueError("Duplicate case")

    def run(*cmd):
        return subprocess.check_output([args.adb, "-s", args.serial, *cmd], timeout=25)

    def shell(cmd):
        return run("shell", cmd).decode("utf-8", "replace").strip()

    def check():
        focus = shell("dumpsys window | grep mCurrentFocus")
        if not re.search(r"\borg\.fcitx\.v058fixture/(?:org\.fcitx\.v058fixture)?\.M23Activity\b", focus):
            raise RuntimeError("Fixture lost focus")
        if shell("pidof " + IME) != pid:
            raise RuntimeError("IME process changed")

    def tap(x, y):
        check()
        shell(f"input tap {x} {y}")

    if shell("getprop ro.kernel.qemu") != "1" or shell("getprop ro.build.version.sdk") != "35":
        raise ValueError("Use an API 35 emulator")
    if shell("wm size").split()[-1] != "1080x2400":
        raise ValueError("Use 1080x2400 portrait")
    if shell("settings get secure default_input_method") != IME + "/org.fcitx.fcitx5.android.input.FcitxInputMethodService":
        raise ValueError("Select the Seesea release IME")
    args.out.mkdir(parents=True, exist_ok=False)
    shell(f"am start -W -n {FIXTURE}/.M23Activity")
    time.sleep(1)
    pid = shell("pidof " + IME)
    if not pid:
        raise RuntimeError("Missing IME")
    tap(220, 288)
    time.sleep(1)
    version = shell("dumpsys package seesea.ime | grep versionCode")
    manifest = dict(codes=codes, version=version, delay=args.delay, xml=args.xml, steps=[])
    write_json(args.out / "run.json", manifest)
    for code in codes:
        tap(780, 288)
        time.sleep(0.9)
        if "mInputShown=true" not in shell("dumpsys input_method | grep mInputShown"):
            raise RuntimeError("Keyboard hidden")
        for i, key in enumerate(code, 1):
            tap(*KEYS[key])
            tapped = time.monotonic()
            time.sleep(args.delay)
            check()
            wait_ms = round((time.monotonic() - tapped) * 1000)
            data = run("exec-out", "screencap", "-p")
            check()
            if not data.startswith(b"\x89PNG\r\n\x1a\n") or data[16:24] != struct.pack(">II", 1080, 2400):
                raise ValueError("Invalid or rotated screenshot")
            name = f"{code}-{i:02}.png"
            (args.out / name).write_bytes(data)
            row = None
            if args.xml:
                try:
                    row = parse_row(shell("uiautomator dump /dev/tty"))
                except (subprocess.SubprocessError, OSError):
                    pass
                check()
            manifest["steps"].append(dict(image=name, sha256=digest(data), row=row, wait_ms=wait_ms))
            write_json(args.out / "run.json", manifest)
            print(name, row, flush=True)
    return replay(args)


def replay(args):
    folder = args.out
    manifest = json.loads((folder / "run.json").read_text(encoding="utf-8"))
    codes = manifest["codes"]
    if not codes or len(set(codes)) != len(codes) or not all(c in CASES for c in codes):
        raise ValueError("Unknown or duplicate case")
    if sum(map(len, codes)) != len(manifest["steps"]):
        raise ValueError("Incomplete capture")
    steps = iter(manifest["steps"])
    review = folder / "review.json"
    manual = json.loads(review.read_text(encoding="utf-8")) if review.exists() else {}
    template, report = {}, {}
    page = ['<meta charset="utf-8"><title>Seesea · 候选回放</title>',
            '<style>body{font:16px sans-serif;margin:auto;max-width:1080px}img{width:100%;display:block}'
            'div{overflow:hidden;aspect-ratio:1080/300}img{transform:translateY(-53%)}a{color:#1658af}</style>']
    failures = pending = 0
    for code in codes:
        names, rows, sources = [], [], []
        for i in range(1, len(code) + 1):
            step = next(steps)
            name = f"{code}-{i:02}.png"
            if step["image"] != name or digest((folder / name).read_bytes()) != step["sha256"]:
                raise ValueError("Screenshot mismatch: " + name)
            template[name] = {"sha256": step["sha256"], "row": None}
            override = manual.get(name, template[name])
            if override["sha256"] != step["sha256"]:
                raise ValueError("Review mismatch: " + name)
            row = override["row"]
            sources.append("review" if row is not None else "xml" if step["row"] is not None else "unknown")
            rows.append(step["row"] if row is None else row)
            names.append(name)
        results = report[code] = score(code, rows)
        for result, name, row, source in zip(results, names, rows, sources):
            result.update(image=name, source=source, candidates=row, target=CASES[code])
            flags = result["flags"]
            failures += int(bool(set(flags) - {"UNKNOWN"}))
            pending += int("UNKNOWN" in flags)
            line = (f'{result["prefix"]} → {CASES[code]}   rank={result["rank"]} '
                    f'limit={result["limit"]}   first={result["first"]}   {source} {" ".join(flags)}')
            print(line)
            page.append(f'<p>{html.escape(line)}</p><a href="{name}"><div><img loading="lazy" src="{name}"></div></a>')
    if set(manual) - set(template):
        raise ValueError("Unexpected review keys")
    if not review.exists():
        write_json(review, template)
    write_json(folder / "report.json", report)
    (folder / "replay.html").write_text("\n".join(page), encoding="utf-8")
    print(f"cases={len(codes)} failures={failures} pending={pending}")
    return 1 if failures else 2 if pending else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    record = commands.add_parser("capture")
    record.add_argument("out", type=Path)
    record.add_argument("--adb", default="adb")
    record.add_argument("--serial", required=True)
    record.add_argument("--delay", type=float, default=0.4)
    record.add_argument("--xml", action="store_true")
    record.add_argument("--case", action="append", choices=CASES)
    commands.add_parser("replay").add_argument("out", type=Path)
    args = parser.parse_args()
    return capture(args) if args.command == "capture" else replay(args)


if __name__ == "__main__":
    sys.exit(main())
