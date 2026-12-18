#!/usr/bin/env node
// NOTE: diagnostics-only; the generated asset is NOT shipped in the APK
// (removed from assets on 2026-11-23 to stay inside the 140 MB APK budget).
// Generates a pinyin-letters -> word index for offline inspection
// A pinyin-letters -> word -> frequency index used by the 26-key (libime)
// side to top up entries that only exist in the nine-key tables.
//
// Format: pinyin<TAB>word<TAB>freq  (pinyin lowercase a-z, no tones/separators)
// - sorted by freq descending, then pinyin, then word
// - at most MAX_PER_PINYIN words per pinyin
// - total file size capped at MAX_BYTES
//
// Usage:
//   node tools/gen_py_supplement.mjs            # write asset
//   node tools/gen_py_supplement.mjs --check    # verify asset is up to date
//   node tools/gen_py_supplement.mjs --print    # print statistics only

import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO = path.resolve(__dirname, "..");
const DEFAULT_OUT = path.join(
  REPO,
  "app/src/main/assets/usr/share/fcitx5/pinyin/py-supplement.txt",
);
const DEFAULT_MODERN = path.resolve(
  REPO,
  "../dictionary-resources-20261023/modern-cn.txt",
);
const DEFAULT_SOGOU_DIR = path.resolve(
  REPO,
  "../dictionary-resources-20261024/sogou-v2/package/source",
);
const DEFAULT_HOTWORDS = path.resolve(
  REPO,
  "../dictionary-private-source-20261023/sogou-import-test/official-hotwords.txt",
);
const DEFAULT_CHARS = path.join(
  REPO,
  "app/src/main/assets/ninekey/t9-chars.tsv",
);
const DEFAULT_SYLLABLES = path.join(
  REPO,
  "app/src/main/assets/ninekey/t9-syllables.tsv",
);
const DEFAULT_FULL = path.join(
  REPO,
  "app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt",
);

const MAX_PER_PINYIN = 30;
const MAX_BYTES = 8 * 1024 * 1024;
const MAX_WORD_CHARS = 6;

const CJK = /^[\u4e00-\u9fff]{1,6}$/;
const PINYIN_OK = /^[a-z]{1,30}$/;

const TONE_MAP = {
  ā: "a", á: "a", ǎ: "a", à: "a",
  ē: "e", é: "e", ě: "e", è: "e",
  ī: "i", í: "i", ǐ: "i", ì: "i",
  ō: "o", ó: "o", ǒ: "o", ò: "o",
  ū: "u", ú: "u", ǔ: "u", ù: "u",
  ǖ: "v", ǘ: "v", ǚ: "v", ǜ: "v", ü: "v",
  ń: "n", ň: "n", ǹ: "n",
  ḿ: "m",
};

function plainPinyin(raw) {
  let out = "";
  for (const ch of raw.toLowerCase()) {
    if (ch >= "a" && ch <= "z") {
      out += ch;
    } else if (TONE_MAP[ch]) {
      out += TONE_MAP[ch];
    }
  }
  return out;
}

function scoreToFreq(score) {
  // modern-cn carries negative log-probabilities (higher is better).
  // Unknown/unscored sources get a low default so they sort after known words.
  const value = Number.isFinite(score) ? score : -6.5;
  return Math.max(1, Math.round((value + 10) * 100));
}

function readLines(file) {
  if (!fs.existsSync(file)) return [];
  return fs.readFileSync(file, "utf8").split(/\r?\n/);
}

function addEntry(entries, word, pinyinRaw, score) {
  if (word.length > MAX_WORD_CHARS || !CJK.test(word)) return 0;
  const pinyin = plainPinyin(pinyinRaw);
  if (!PINYIN_OK.test(pinyin)) return 0;
  const key = `${pinyin}\t${word}`;
  const prev = entries.get(key);
  if (prev === undefined || score > prev) entries.set(key, score);
  return 1;
}

function loadModern(entries, file) {
  let n = 0;
  if (!fs.existsSync(file)) {
    console.warn(`gen_py_supplement: missing modern source ${file}`);
    return n;
  }
  for (const line of readLines(file)) {
    if (!line || line.startsWith("#")) continue;
    const parts = line.split(/\s+/);
    if (parts.length < 2) continue;
    const word = parts[0];
    const pinyin = parts[1];
    const score = parts.length >= 3 ? Number(parts[2]) : -6.5;
    n += addEntry(entries, word, pinyin, score);
  }
  return n;
}

function loadSogouLike(entries, file, score) {
  let n = 0;
  if (!fs.existsSync(file)) return n;
  for (const line of readLines(file)) {
    if (!line || line.startsWith("#")) continue;
    const parts = line.split("\t");
    if (parts.length < 2) continue;
    const word = parts[0].trim();
    const pinyin = parts[1].trim();
    n += addEntry(entries, word, pinyin, score);
  }
  return n;
}

function loadSyllableCodes(file) {
  const byCode = new Map();
  if (!fs.existsSync(file)) return byCode;
  for (const line of readLines(file)) {
    if (!line || line.startsWith("#")) continue;
    const [syllable, code, freqRaw] = line.split("\t");
    if (!syllable || !/^[a-z]+$/.test(syllable) || !/^[2-9]+$/.test(code)) continue;
    const freq = Number(freqRaw) || 0;
    const prev = byCode.get(code);
    if (!prev || freq > prev.freq) byCode.set(code, { syllable, freq });
  }
  return byCode;
}

function loadCharacters(entries, charsFile, byCode) {
  let n = 0;
  if (!fs.existsSync(charsFile)) return n;
  let index = 0;
  for (const line of readLines(charsFile)) {
    if (!line || line.startsWith("#")) continue;
    const [code, ch] = line.split("\t");
    if (!ch) continue;
    const reading = byCode.get(code);
    if (reading) n += addEntry(entries, ch, reading.syllable, 1000 - (index % 5000) * 0.01);
    index++;
  }
  return n;
}

function loadFullTable(entries, fullFile) {
  let n = 0;
  if (!fs.existsSync(fullFile)) return n;
  for (const line of readLines(fullFile)) {
    if (!line || line.startsWith("#")) continue;
    const eq = line.indexOf("=");
    if (eq < 0) continue;
    const tokens = line.slice(eq + 1).split("|");
    for (let i = 0; i + 1 < tokens.length; i += 2) {
      n += addEntry(entries, tokens[i], tokens[i + 1], -5.0);
    }
  }
  return n;
}

function listSogouFiles(dir) {
  if (!fs.existsSync(dir) || !fs.statSync(dir).isDirectory()) return [];
  return fs
    .readdirSync(dir)
    .filter((name) => name.endsWith(".txt"))
    .sort()
    .map((name) => path.join(dir, name));
}

function build({ modern, sogouDir, hotwords, chars, syllables, full }) {
  const entries = new Map();
  let scanned = 0;
  scanned += loadModern(entries, modern);
  for (const file of listSogouFiles(sogouDir)) {
    scanned += loadSogouLike(entries, file, -7.0);
  }
  if (hotwords) scanned += loadSogouLike(entries, hotwords, -7.5);
  const byCode = loadSyllableCodes(syllables);
  scanned += loadCharacters(entries, chars, byCode);
  scanned += loadFullTable(entries, full);

  // Group by pinyin, keep the best MAX_PER_PINYIN words per pinyin.
  const byPinyin = new Map();
  for (const [key, score] of entries) {
    const [pinyin, word] = key.split("\t");
    let list = byPinyin.get(pinyin);
    if (!list) {
      list = [];
      byPinyin.set(pinyin, list);
    }
    list.push({ pinyin, word, score: scoreToFreq(score) });
  }

  const rows = [];
  for (const list of byPinyin.values()) {
    list.sort((a, b) => b.score - a.score || (a.word < b.word ? -1 : 1));
    rows.push(...list.slice(0, MAX_PER_PINYIN));
  }
  rows.sort(
    (a, b) =>
      b.score - a.score ||
      (a.pinyin < b.pinyin ? -1 : a.pinyin > b.pinyin ? 1 : 0) ||
      (a.word < b.word ? -1 : a.word > b.word ? 1 : 0),
  );

  // Cap total size by dropping the lowest-frequency tail.
  let text = rows.map((r) => `${r.pinyin}\t${r.word}\t${r.score}\n`).join("");
  let kept = rows;
  if (Buffer.byteLength(text, "utf8") > MAX_BYTES) {
    let lo = 0;
    let hi = rows.length;
    while (lo < hi) {
      const mid = (lo + hi + 1) >> 1;
      const candidate = rows
        .slice(0, mid)
        .map((r) => `${r.pinyin}\t${r.word}\t${r.score}\n`)
        .join("");
      if (Buffer.byteLength(candidate, "utf8") <= MAX_BYTES) lo = mid;
      else hi = mid - 1;
    }
    kept = rows.slice(0, lo);
    text = kept.map((r) => `${r.pinyin}\t${r.word}\t${r.score}\n`).join("");
  }

  return {
    text,
    scanned,
    unique: entries.size,
    pinyinCount: byPinyin.size,
    kept: kept.length,
    bytes: Buffer.byteLength(text, "utf8"),
    truncated: kept.length < rows.length,
  };
}

function parseArgs(argv) {
  const opts = {
    out: DEFAULT_OUT,
    modern: DEFAULT_MODERN,
    sogouDir: DEFAULT_SOGOU_DIR,
    hotwords: DEFAULT_HOTWORDS,
    chars: DEFAULT_CHARS,
    syllables: DEFAULT_SYLLABLES,
    full: DEFAULT_FULL,
    check: false,
    print: false,
  };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === "--check") opts.check = true;
    else if (a === "--print") opts.print = true;
    else if (a === "--out") opts.out = path.resolve(argv[++i]);
    else if (a === "--modern") opts.modern = path.resolve(argv[++i]);
    else if (a === "--sogou-dir") opts.sogouDir = path.resolve(argv[++i]);
    else if (a === "--hotwords") opts.hotwords = path.resolve(argv[++i]);
    else if (a === "--chars") opts.chars = path.resolve(argv[++i]);
    else if (a === "--syllables") opts.syllables = path.resolve(argv[++i]);
    else if (a === "--full") opts.full = path.resolve(argv[++i]);
    else if (a === "--help" || a === "-h") {
      console.log(
        "usage: node tools/gen_py_supplement.mjs [--check|--print] [--out FILE] [--modern FILE] [--sogou-dir DIR] [--hotwords FILE]",
      );
      process.exit(0);
    } else {
      console.error(`gen_py_supplement: unknown argument ${a}`);
      process.exit(2);
    }
  }
  return opts;
}

function validate(text) {
  const lines = text.split("\n");
  if (lines.length && lines[lines.length - 1] === "") lines.pop();
  const seen = new Set();
  const perPinyin = new Map();
  let prevScore = Number.POSITIVE_INFINITY;
  for (let i = 0; i < lines.length; i++) {
    const parts = lines[i].split("\t");
    if (parts.length !== 3) throw new Error(`line ${i + 1}: expected 3 columns`);
    const [pinyin, word, freqRaw] = parts;
    if (!PINYIN_OK.test(pinyin)) throw new Error(`line ${i + 1}: bad pinyin`);
    if (!CJK.test(word)) throw new Error(`line ${i + 1}: bad word`);
    const freq = Number(freqRaw);
    if (!Number.isInteger(freq) || freq <= 0) {
      throw new Error(`line ${i + 1}: bad freq`);
    }
    if (freq > prevScore) throw new Error(`line ${i + 1}: not sorted by freq`);
    prevScore = freq;
    const key = `${pinyin}\t${word}`;
    if (seen.has(key)) throw new Error(`line ${i + 1}: duplicate ${key}`);
    seen.add(key);
    const count = (perPinyin.get(pinyin) || 0) + 1;
    if (count > MAX_PER_PINYIN) {
      throw new Error(`line ${i + 1}: too many words for ${pinyin}`);
    }
    perPinyin.set(pinyin, count);
  }
  return { lines: lines.length, pinyinCount: perPinyin.size };
}

function main() {
  const opts = parseArgs(process.argv.slice(2));
  const result = build(opts);

  if (opts.print) {
    console.log(
      `scanned=${result.scanned} unique=${result.unique} pinyin=${result.pinyinCount} kept=${result.kept} bytes=${result.bytes} truncated=${result.truncated}`,
    );
    return;
  }

  if (opts.check) {
    if (!fs.existsSync(opts.out)) {
      console.error(`gen_py_supplement: missing ${opts.out}`);
      process.exit(1);
    }
    const actual = fs.readFileSync(opts.out, "utf8");
    const stats = validate(actual);
    if (actual !== result.text) {
      console.error("gen_py_supplement: asset is out of date");
      process.exit(1);
    }
    console.log(
      `OK: py-supplement.txt (${stats.lines} lines, ${stats.pinyinCount} pinyin, ${Buffer.byteLength(actual, "utf8")} bytes)`,
    );
    return;
  }

  const stats = validate(result.text);
  fs.mkdirSync(path.dirname(opts.out), { recursive: true });
  fs.writeFileSync(opts.out, result.text, "utf8");
  console.log(
    `wrote ${opts.out}: ${stats.lines} lines, ${stats.pinyinCount} pinyin, ${result.bytes} bytes (scanned ${result.scanned} rows, truncated=${result.truncated})`,
  );
}

main();
