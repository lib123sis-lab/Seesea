#!/usr/bin/env python3
"""Generate the nine-key emoji shortcut table.

Output: app/src/main/assets/ninekey/t9-emoji.tsv

Format is intentionally two columns (`digits<TAB>emoji`).  NineKeyEmoji.kt takes
everything after the first TAB as the emoji text, so a third column would be
rendered as `emoji<TAB>freq` inside the candidate window.  The frequency used
for cold-start ordering lives in ROWS below and decides the order inside a
digits group; the shipped file only needs the ordered pairs.

One emoji per digits key: T9AssetExpectationTest.parseTab asserts that keys are
unique, and the reader appends at most two candidates per key anyway.

Usage:
  python tools/gen_t9_emoji.py --check
  python tools/gen_t9_emoji.py --write
"""

import argparse
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_OUT = os.path.join(ROOT, "app", "src", "main", "assets", "ninekey", "t9-emoji.tsv")

HEADER = "# t9-emoji v2: digits<TAB>emoji, one emoji per key, frequency order (no third column; the IME reads the rest of the line as the emoji)"

# (digits, emoji, frequency, label) — frequency only drives ordering; labels
# document the coverage groups from the 二.7 feedback item.
ROWS = [
    ("233", "🤣", 1000, "笑哭"),
    ("555", "😭", 1000, "大哭"),
    ("666", "😄", 1000, "大笑"),
    ("74", "😂", 1000, "笑哭"),
    ("75", "🤔", 1000, "思考"),
    ("777", "😡", 1000, "生气"),
    ("888", "😎", 1000, "酷"),
    ("9494", "😅", 1000, "尴尬笑"),
    ("6", "🐮", 900, "牛"),
    ("22", "🫂", 900, "抱抱"),
    ("23", "🎂", 800, "生日"),
    ("24", "🍉", 950, "吃瓜"),
    ("25", "🤫", 800, "安静"),
    ("26", "😇", 850, "天使"),
    ("27", "😩", 850, "累"),
    ("28", "🙏", 900, "拜托"),
    ("29", "❤️", 950, "爱心"),
    ("32", "😰", 850, "紧张"),
    ("33", "😚", 800, "么么"),
    ("34", "🤬", 850, "发火"),
    ("35", "😢", 850, "大哭"),
    ("36", "😉", 850, "眨眼"),
    ("37", "😞", 850, "失落"),
    ("38", "🤯", 850, "崩溃"),
    ("39", "👍", 950, "点赞"),
    ("42", "🤤", 850, "好吃"),
    ("43", "😌", 850, "舒心"),
    ("44", "😱", 850, "害怕"),
    ("45", "😶", 850, "沉默"),
    ("46", "😈", 850, "恶魔"),
    ("47", "😷", 800, "口罩"),
    ("48", "🐶", 950, "狗头"),
    ("49", "👏", 950, "鼓掌"),
    ("52", "😋", 850, "馋嘴"),
    ("53", "☕", 900, "咖啡"),
    ("54", "🥶", 800, "冷汗"),
    ("55", "😤", 900, "急了"),
    ("56", "🤗", 850, "拥抱"),
    ("57", "🎊", 800, "撒花"),
    ("58", "😜", 850, "调皮"),
    ("59", "💪", 950, "加油"),
    ("62", "🍺", 850, "啤酒"),
    ("63", "🍰", 850, "蛋糕"),
    ("64", "🍜", 850, "面条"),
    ("65", "🍚", 850, "吃饭"),
    ("66", "🥳", 850, "派对"),
    ("67", "😖", 850, "难受"),
    ("68", "🫡", 800, "敬礼"),
    ("69", "🎉", 900, "庆祝"),
    ("72", "😬", 850, "尴尬"),
    ("73", "💔", 900, "破防"),
    ("76", "🌹", 850, "玫瑰"),
    ("77", "😘", 900, "亲亲"),
    ("78", "🎵", 850, "音乐"),
    ("79", "💤", 850, "睡觉"),
    ("82", "💘", 800, "心动"),
    ("83", "🚀", 900, "火箭"),
    ("84", "⚽", 850, "足球"),
    ("85", "🏀", 850, "篮球"),
    ("86", "🎮", 850, "游戏"),
    ("87", "😝", 800, "吐舌"),
    ("88", "🍻", 850, "干杯"),
    ("89", "😏", 850, "偷笑"),
    ("92", "😴", 900, "晚安"),
    ("93", "😊", 900, "开心"),
    ("94", "🎆", 900, "烟花"),
    ("95", "😆", 850, "笑哭"),
    ("96", "💻", 850, "电脑"),
    ("97", "🥺", 900, "委屈"),
    ("98", "📚", 850, "读书"),
    ("99", "😑", 900, "无语"),
    ("426", "😁", 900, "憨笑"),
    ("543", "🎁", 900, "礼物"),
    ("593", "😲", 850, "惊讶"),
    ("993", "❓", 850, "疑问"),
]


def render():
    digits_seen = set()
    emoji_seen = set()
    for digits, emoji, _freq, _label in ROWS:
        if not digits or not all(ch in "23456789" for ch in digits):
            raise SystemExit(f"invalid digits key {digits!r}")
        if digits in digits_seen:
            raise SystemExit(f"duplicate digits key {digits!r} (tests require unique keys)")
        if not emoji:
            raise SystemExit(f"empty emoji for {digits}")
        if emoji in emoji_seen:
            raise SystemExit(f"duplicate emoji {emoji!r}")
        digits_seen.add(digits)
        emoji_seen.add(emoji)
    ordered = sorted(ROWS, key=lambda row: (-row[2], row[0]))
    lines = [HEADER]
    lines.extend(f"{digits}\t{emoji}" for digits, emoji, _freq, _label in ordered)
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", default=DEFAULT_OUT)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--check", action="store_true")
    group.add_argument("--write", action="store_true")
    args = parser.parse_args()

    text = render()
    if args.write:
        with open(args.out, "w", encoding="utf-8", newline="\n") as handle:
            handle.write(text)
        print(f"t9-emoji: {len(ROWS)} rows -> {os.path.relpath(args.out, ROOT)}")
        return 0

    try:
        with open(args.out, encoding="utf-8") as handle:
            current = handle.read()
    except FileNotFoundError:
        print(f"MISSING: {args.out}")
        return 1
    if current != text:
        print(f"STALE: {os.path.relpath(args.out, ROOT)} differs from tools/gen_t9_emoji.py; run --write")
        return 1
    print(f"OK: {len(ROWS)} emoji rows match tools/gen_t9_emoji.py")
    return 0


if __name__ == "__main__":
    sys.exit(main())
