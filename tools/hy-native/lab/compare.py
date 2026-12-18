"""Summarize raw probe output. Text agreement measures drift, not correctness."""
import csv
import statistics
import sys
from pathlib import Path

folder = Path(sys.argv[1])
cases = Path(__file__).with_name("cases.txt").read_text(encoding="utf-8").splitlines()
variants = {}
for label in "ABCD":
    lines = (folder / (label + ".tsv")).read_text(encoding="utf-8").split("\n")
    if lines[-1] == "":
        lines.pop()
    if len(lines) != len(cases):
        raise ValueError(f"{label}: incomplete run, got {len(lines)} of {len(cases)}")
    results = []
    for line in lines:
        elapsed, text = line.split("\t", 1)
        if not text.strip() or text.startswith("ERROR "):
            raise ValueError(f"{label} at {len(results)+1}: decode failure")
        results.append((int(elapsed), text.replace(chr(31), "\n")))
    variants[label] = results
    warm = [row[0] for row in results[1:]]
    print(label, "first ms", results[0][0], "median warm ms", statistics.median(warm),
          "sum ms", sum(warm), "equal to A", sum(a[1] == b[1] for a, b in zip(variants["A"], results)))

with (folder / "comparison.csv").open("w", newline="", encoding="utf-8-sig") as out:
    writer = csv.writer(out)
    writer.writerow(["id", "source", "target", "style", "input", *variants, *(k+"_ms" for k in variants)])
    for i, case in enumerate(cases):
        rows = [v[i] for v in variants.values()]
        writer.writerow([i+1, *case.split("|", 3), *(r[1] for r in rows), *(r[0] for r in rows)])

# Standalone human review, with escaped cell content and no external assets.
from html import escape

languages = {"0":"中文", "1":"英语", "2":"日语", "3":"法语", "4":"德语", "5":"俄语",
             "6":"韩语", "29":"希伯来语", "voice":"口述稿"}
labels = ["A · 原版 Q6", "B · Q4", "C · Q3 裁词表", "D · Q3 全词表"]
body = []
for i, case in enumerate(cases):
    src, dst, style, text = case.split("|", 3)
    values = [v[i][1] for v in variants.values()]
    marks = " ".join(s for s, cond in (
        ("bc", values[1] != values[2]), ("cd", values[2] != values[3]),
        ("diff", len(set(values)) > 1), ("rewrite", src == dst or src == "voice"),
    ) if cond)
    left = f"<small>{i+1:02}　{languages[src]} → {languages[dst]} · {['自然','口语','正式','简洁','学术','商务','文学'][int(style)]}</small>"
    cells = "".join(
        f'<td class="{"changed" if j and v != values[0] else ""}"><div dir="auto">{escape(v)}</div></td>'
        for j, v in enumerate(values))
    body.append(f'<tr class="{marks}"><th>{left}<div dir="auto">{escape(text)}</div></th>{cells}</tr>')

page = """<!doctype html><html lang="zh"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Seesea · 混元翻译对照</title>
<style>
body{font:16px/1.6 system-ui;margin:2.5vw;color:#182839;background:#f3f6fa}
h1{font-size:25px;margin:0}p,small{color:#55677a}small{display:block;font-weight:400;margin-bottom:.45em}
table{width:100%;border-spacing:0;background:white;table-layout:fixed}
th,td{text-align:start;padding:16px;vertical-align:top;border-bottom:1px solid #dae1e8;overflow-wrap:anywhere}
thead th{position:sticky;top:0;background:#244669;color:white}
.changed{background:#e2effe}button{border:0;border-radius:24px;padding:10px 16px;margin:0 5px 14px 0;color:#244669;background:#e0e9f5;cursor:pointer;font:inherit}
button[aria-pressed=true]{background:#1758b8;color:white}#count{margin-left:10px}
@media(max-width:850px){table{min-width:990px}body{font-size:14px}}
</style>
<h1>Seesea · 混元翻译对照</h1>
<p>41 条固定输入 · 8 种语言 · 浅蓝色标出与原版文字不同的结果。文字不同不一定是翻译错误。口述稿使用固定文本，未经过语音识别。</p>
<nav><button data-mode="" aria-pressed="true">全部</button><button data-mode="bc">B 与 C 不同</button>
<button data-mode="cd">C 与 D 不同</button><button data-mode="diff">与原版有差异</button>
<button data-mode="rewrite">改写</button><span id="count" aria-live="polite"></span></nav>
<table><thead><tr><th>输入</th>""" + "".join(f"<th>{s}</th>" for s in labels) + "</tr></thead><tbody>" + "".join(body) + """</tbody></table>
<script>
const buttons=document.querySelectorAll('button'), rows=document.querySelectorAll('tbody tr');
buttons.forEach(b=>b.onclick=()=>{
 let n=0;
 buttons.forEach(x=>x.setAttribute('aria-pressed',String(x===b)));
 rows.forEach(r=>{r.hidden=!!b.dataset.mode&&!r.classList.contains(b.dataset.mode);if(!r.hidden)n++});
 document.getElementById('count').textContent=n+' 条'
});
buttons[0].click()
</script></html>"""
(folder / "comparison.html").write_text(page, encoding="utf-8")
