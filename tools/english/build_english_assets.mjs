// Builds the English word list (t9-en.txt) and a small English bigram table
// from the wiki corpus that is already on disk. Deterministic: same input -> same output.
import fs from 'node:fs';
import path from 'node:path';

const ROOT = process.cwd();
const CORPUS = path.join(ROOT, '..', 'corpus', 'zhwiki.jsonl');
const OUT_WORDS = path.join(ROOT, 'app/src/main/assets/usr/share/fcitx5/pinyin/t9-en.txt');
const OUT_BIGRAM = path.join(ROOT, 'app/src/main/assets/ranking/english-bigram.tsv');
const MAX_BYTES = Number(process.env.EN_MAX_BYTES ?? 100 * 1024 * 1024);
const MAX_WORDS = Number(process.env.EN_MAX_WORDS ?? 8000);
const MIN_COUNT = Number(process.env.EN_MIN_COUNT ?? 12);
const MAX_PAIRS = Number(process.env.EN_MAX_PAIRS ?? 120000);
const PAIR_MIN = Number(process.env.EN_PAIR_MIN ?? 4);

const WORD = /[A-Za-z][A-Za-z'-]{1,24}/g;

const words = new Map();
const pairs = new Map();
let bytes = 0;
const fd = fs.openSync(CORPUS, 'r');
const buf = Buffer.alloc(4 * 1024 * 1024);
let carry = '';
let stop = false;
while (!stop) {
  const read = fs.readSync(fd, buf, 0, buf.length, null);
  if (read <= 0) break;
  bytes += read;
  const text = carry + buf.subarray(0, read).toString('utf8');
  const lines = text.split('\n');
  carry = lines.pop() ?? '';
  for (const line of lines) {
    if (!line.includes('"completion"')) continue;
    let completion;
    try {
      completion = JSON.parse(line).completion;
    } catch {
      continue;
    }
    if (!completion) continue;
    const toks = [];
    for (const m of completion.matchAll(WORD)) {
      const w = m[0].toLowerCase();
      toks.push(w);
      words.set(w, (words.get(w) ?? 0) + 1);
    }
    for (let i = 0; i + 1 < toks.length; i++) {
      const a = toks[i];
      const b = toks[i + 1];
      if (a === b) continue;
      const key = a + '\t' + b;
      pairs.set(key, (pairs.get(key) ?? 0) + 1);
    }
  }
  if (bytes >= MAX_BYTES) stop = true;
}
fs.closeSync(fd);

const existing = fs.existsSync(OUT_WORDS)
  ? fs
      .readFileSync(OUT_WORDS, 'utf8')
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean)
  : [];
const merged = new Map();
for (const w of existing) {
  if (/^[a-z][a-z'-]*$/.test(w)) merged.set(w, 1 << 20);
}
for (const [w, c] of words) {
  if (c >= MIN_COUNT && /^[a-z][a-z'-]*$/.test(w)) merged.set(w, c);
}
const ranked = [...merged.entries()]
  .sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1))
  .map(([w]) => w);
const keep = new Set(ranked.slice(0, MAX_WORDS));
const wordLines = ranked.filter((w) => keep.has(w) && w.length >= 2).slice(0, MAX_WORDS);
fs.writeFileSync(OUT_WORDS, wordLines.join('\n') + '\n', 'utf8');

const total = [...pairs.values()].reduce((a, b) => a + b, 0) || 1;
const top = [...pairs.entries()]
  .filter(([, c]) => c >= PAIR_MIN)
  .map(([k, c]) => {
    const [a, b] = k.split('\t');
    return { a, b, score: Math.log10(c / total) };
  })
  .filter((p) => keep.has(p.a) && keep.has(p.b))
  .sort((x, y) => y.score - x.score || (x.a < y.a ? -1 : x.a > y.a ? 1 : 0))
  .slice(0, MAX_PAIRS);
fs.mkdirSync(path.dirname(OUT_BIGRAM), { recursive: true });
fs.writeFileSync(
  OUT_BIGRAM,
  top.map((p) => `${p.a}\t${p.b}\t${p.score.toFixed(4)}`).join('\n') + '\n',
  'utf8',
);
console.log(
  JSON.stringify({
    bytes,
    words: wordLines.length,
    pairs: top.length,
    wordFile: path.relative(ROOT, OUT_WORDS),
    bigramFile: path.relative(ROOT, OUT_BIGRAM),
  }),
);
