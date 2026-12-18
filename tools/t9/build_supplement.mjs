#!/usr/bin/env node
/*
 * Build the A1 supplement source consumed by `tools/gen_t9_all.py --sogou`.
 *
 * A1 ("fill the existing corpora") starts from the words this repository
 * already ships pinyin for:
 *
 *   * app/src/main/assets/hotword/merged.tsv      word, pinyin, weight, category
 *   * app/src/main/assets/ranking/common-phrases.tsv   pinyin, word
 *   * tools/hotword/seeds/*.tsv                    word, weight, category (3 cols)
 *                                                  or word, pinyin, weight, category (4 cols)
 *
 * It keeps only the words that are absent from the current `t9-all.txt`
 * baseline, normalises the pinyin (lowercase, no apostrophes) and writes
 * `word<TAB>pinyin<TAB>score` lines for the generator.
 *
 * The score is deliberately *below* every real dictionary score (the generator
 * treats negative values as log10 probabilities, higher = more common, and
 * neutralises zero/positive weights to -4.5).  A word that lands in a key which
 * is already at `--max-per-key` therefore loses to the existing words and is
 * dropped instead of displacing them; the supplement can only occupy free
 * seats.  Pass `--score` to change that trade-off.
 *
 * Usage:
 *   node tools/t9/build_supplement.mjs                    # write work/t9-supplement.txt
 *   node tools/t9/build_supplement.mjs --check            # exit 1 if the file is stale
 *   node tools/t9/build_supplement.mjs --json             # machine readable report
 *
 * Exit codes: 0 = ok, 1 = --check mismatch or too few candidates, 2 = usage.
 */
import { existsSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = resolve(HERE, "..", "..");
const ASSETS = join(ROOT, "app", "src", "main", "assets");
const HOTWORD_MERGED = join(ASSETS, "hotword", "merged.tsv");
const COMMON_PHRASES = join(ASSETS, "ranking", "common-phrases.tsv");
const SEED_DIR = join(ROOT, "tools", "hotword", "seeds");
const DEFAULT_BASELINE = join(ROOT, "work", "t9-binary-20261125", "t9-all.txt");
const DEFAULT_OUT = join(ROOT, "work", "t9-supplement.txt");

const MIN_WORD = 2;
const MAX_WORD = 10;
const HAN = /^[\u4e00-\u9fff]+$/;
const PINYIN = /^[a-z]{1,60}$/;

function parseArgs(argv) {
  const options = {
    baseline: DEFAULT_BASELINE,
    out: DEFAULT_OUT,
    score: -8.0,
    minWords: 1,
    check: false,
    json: false,
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--baseline") options.baseline = argv[++i];
    else if (arg === "--out") options.out = argv[++i];
    else if (arg === "--score") options.score = Number(argv[++i]);
    else if (arg === "--min-words") options.minWords = Number(argv[++i]);
    else if (arg === "--check") options.check = true;
    else if (arg === "--json") options.json = true;
    else if (arg === "--help" || arg === "-h") {
      console.log("usage: node tools/t9/build_supplement.mjs [--baseline t9-all.txt] [--out file] [--score -8] [--check] [--json]");
      process.exit(0);
    } else throw new Error(`unknown argument ${arg}`);
  }
  if (!Number.isFinite(options.score) || options.score >= 0 || options.score <= -9.9) {
    throw new Error(`--score must be in (-9.9, 0), got ${options.score}`);
  }
  return options;
}

function lines(path) {
  if (!existsSync(path)) return [];
  return readFileSync(path, "utf8").split("\n");
}

/** Words already present in the baseline table (right side of `digits=`). */
function loadBaseline(path) {
  const words = new Set();
  let bytes = 0;
  for (const raw of lines(path)) {
    const line = raw.trim();
    if (!line || line.startsWith("#")) continue;
    const eq = line.indexOf("=");
    if (eq <= 0) continue;
    for (const word of line.slice(eq + 1).split("|")) {
      if (word) words.add(word);
    }
    bytes += raw.length + 1;
  }
  return { words, bytes };
}

/** Digit key for a full pinyin reading; mirrors tools/gen_t9_all.py. */
const DIGITS = {};
for (const [letters, digit] of [
  ["abc", "2"], ["def", "3"], ["ghi", "4"], ["jkl", "5"],
  ["mno", "6"], ["pqrs", "7"], ["tuv", "8"], ["wxyz", "9"],
]) {
  for (const ch of letters) DIGITS[ch] = digit;
}

function keyFor(pinyin) {
  let key = "";
  for (const ch of pinyin) {
    const digit = DIGITS[ch];
    if (!digit) return null;
    key += digit;
  }
  return key.length >= MIN_WORD && key.length <= MAX_WORD ? key : null;
}

/** Seats already taken per digit key in the baseline. */
function loadKeyCounts(path) {
  const counts = new Map();
  for (const raw of lines(path)) {
    const line = raw.trim();
    const eq = line.indexOf("=");
    if (!line || eq <= 0) continue;
    counts.set(line.slice(0, eq), line.slice(eq + 1).split("|").length);
  }
  return counts;
}

function normalisePinyin(raw) {
  const pinyin = raw.toLowerCase().replace(/['\s]/g, "");
  return PINYIN.test(pinyin) ? pinyin : null;
}

function addCandidate(map, word, pinyin) {
  if (!HAN.test(word) || word.length < MIN_WORD || word.length > MAX_WORD) return;
  const normalised = normalisePinyin(pinyin);
  if (!normalised || !keyFor(normalised)) return;
  if (!map.has(word)) map.set(word, normalised);
}

function readHotwordMerged(map) {
  let rows = 0;
  for (const raw of lines(HOTWORD_MERGED)) {
    const line = raw.trim();
    if (!line || line.startsWith("#")) continue;
    const parts = line.split("\t");
    if (parts.length < 2) continue;
    addCandidate(map, parts[0].trim(), parts[1]);
    rows++;
  }
  return rows;
}

function readCommonPhrases(map) {
  let rows = 0;
  for (const raw of lines(COMMON_PHRASES)) {
    const line = raw.trim();
    if (!line || line.startsWith("#")) continue;
    const parts = line.split("\t");
    if (parts.length < 2) continue;
    addCandidate(map, parts[1].trim(), parts[0]);
    rows++;
  }
  return rows;
}

function readSeeds(map) {
  if (!existsSync(SEED_DIR)) return 0;
  let rows = 0;
  for (const name of readdirSync(SEED_DIR).filter((entry) => entry.endsWith(".tsv")).sort()) {
    for (const raw of lines(join(SEED_DIR, name))) {
      const line = raw.trim();
      if (!line || line.startsWith("#")) continue;
      const parts = line.split("\t");
      // 3 columns: word, weight, category -- pinyin is resolved by the baseline.
      // 4 columns: word, pinyin, weight, category.
      if (parts.length >= 4) addCandidate(map, parts[0].trim(), parts[1]);
      rows++;
    }
  }
  return rows;
}

function build(options) {
  const baseline = loadBaseline(options.baseline);
  const keyCounts = loadKeyCounts(options.baseline);
  const candidates = new Map();
  const sources = {
    hotwordMerged: readHotwordMerged(candidates),
    commonPhrases: readCommonPhrases(candidates),
    seeds: readSeeds(candidates),
  };

  const missing = [];
  let fits = 0;
  let full = 0;
  for (const [word, pinyin] of candidates) {
    if (baseline.words.has(word)) continue;
    missing.push({ word, pinyin, key: keyFor(pinyin) });
    const taken = keyCounts.get(keyFor(pinyin)) ?? 0;
    if (taken < 32) fits++;
    else full++;
  }
  missing.sort((a, b) => a.word.localeCompare(b.word, "zh-Hans-CN") || a.pinyin.localeCompare(b.pinyin));

  const text =
    "# A1 supplement: words this repository already has pinyin for but the\n" +
    "# t9-all baseline never kept.  Generated by tools/t9/build_supplement.mjs.\n" +
    `# score=${options.score} (only fills free seats; never displaces a real score)\n` +
    missing.map((entry) => `${entry.word}\t${entry.pinyin}\t${options.score}`).join("\n") +
    (missing.length ? "\n" : "");

  return {
    text,
    score: options.score,
    sources,
    candidates: candidates.size,
    baselineWords: baseline.words.size,
    missing: missing.length,
    missingFitsFreeSeat: fits,
    missingOnFullKey: full,
    bytes: Buffer.byteLength(text, "utf8"),
  };
}

function main() {
  const options = parseArgs(process.argv.slice(2));
  const result = build(options);
  const report = { ...result };
  delete report.text;

  if (options.check) {
    const current = existsSync(options.out) ? readFileSync(options.out, "utf8") : null;
    if (current !== result.text) {
      console.error(`t9 supplement is stale: run node tools/t9/build_supplement.mjs --out ${options.out}`);
      process.exit(1);
    }
    console.log(`t9 supplement is up to date (${result.missing} words, ${result.bytes} bytes)`);
    return;
  }

  writeFileSync(options.out, result.text);
  if (result.missing < options.minWords) {
    console.error(`only ${result.missing} missing word(s), expected at least ${options.minWords}`);
    process.exit(1);
  }
  if (options.json) console.log(JSON.stringify(report, null, 2));
  else {
    console.log(
      `supplement -> ${options.out}: ${result.missing} word(s), ${result.bytes} bytes ` +
        `(${result.missingFitsFreeSeat} fit a free seat, ${result.missingOnFullKey} would need a full key)`,
    );
    console.log(
      `  candidates: ${result.candidates} ` +
        `(hotword ${result.sources.hotwordMerged}, common-phrases ${result.sources.commonPhrases}, seeds ${result.sources.seeds})`,
    );
  }
}

try {
  main();
} catch (error) {
  console.error(`build_supplement: ${error.message}`);
  process.exit(2);
}
