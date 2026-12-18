#!/usr/bin/env node
/**
 * Derive the 26-key abbreviation table (`pinyin/abbrev-letters.tsv`) from the
 * nine-key abbreviation table (`ninekey/t9-abbrev.tsv`).
 *
 * `t9-abbrev.tsv` stores `digits<TAB>word` where the digits are the T9 encoding
 * of whatever Latin string the user actually types (initials such as `zgdx` for
 * 中国电信, full pinyin such as `haoba` for 好吧, or a prefix such as `bu` for
 * 不要). The 26-key keyboard needs the Latin string itself, so this generator
 * recovers it from the word's pinyin:
 *
 *   1. pinyin initials (`zhongguo dianxin` -> `zgdx`)
 *   2. the full pinyin without apostrophes (`hao ba` -> `haoba`)
 *   3. the shortest prefix of the full pinyin whose T9 digits equal the key
 *
 * Rows whose key cannot be explained by their pinyin are reported and skipped
 * (they are bucket-first approximations in t9-abbrev, not real abbreviations).
 *
 * Output format: `letters<TAB>word<TAB>frequency`, at most 12 words per key,
 * frequency descending. Frequency comes from tools/t9_curated.tsv (1000) and
 * otherwise from the negative log10 score in the corpus, so the pinned words
 * stay at the top of their key.
 *
 * Usage:
 *   node tools/gen_26key_abbrev.mjs --write
 *   node tools/gen_26key_abbrev.mjs --check
 *   node tools/gen_26key_abbrev.mjs --check --verbose
 *
 * The pinyin source is `--corpus` (default ../work/t9-corpus.txt); the shipped
 * asset is committed, so CI only needs --check with the corpus present.
 */
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const ABBREV = join(ROOT, "app", "src", "main", "assets", "ninekey", "t9-abbrev.tsv");
const CURATED = join(ROOT, "tools", "t9_curated.tsv");
const OUT = join(ROOT, "app", "src", "main", "assets", "pinyin", "abbrev-letters.tsv");
const DEFAULT_CORPUS = resolve(ROOT, "..", "work", "t9-corpus.txt");
const MAX_PER_KEY = 12;

const DIGITS = {};
for (const [letters, digit] of [
  ["abc", "2"], ["def", "3"], ["ghi", "4"], ["jkl", "5"],
  ["mno", "6"], ["pqrs", "7"], ["tuv", "8"], ["wxyz", "9"],
]) {
  for (const ch of letters) DIGITS[ch] = digit;
}

function toDigits(text) {
  let out = "";
  for (const ch of text) {
    const digit = DIGITS[ch];
    if (!digit) return null;
    out += digit;
  }
  return out;
}

function readAbbrev() {
  const rows = [];
  const errors = [];
  const lines = readFileSync(ABBREV, "utf8").split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (!line || line.startsWith("#")) continue;
    const cols = line.split("\t");
    if (cols.length < 2) {
      errors.push(`t9-abbrev:${i + 1}: expected digits<TAB>word`);
      continue;
    }
    const digits = cols[0].trim();
    const word = cols[1].trim();
    if (!/^[2-9]+$/.test(digits)) errors.push(`t9-abbrev:${i + 1}: bad digits ${JSON.stringify(digits)}`);
    else if (!word) errors.push(`t9-abbrev:${i + 1}: empty word`);
    else rows.push({ digits, word });
  }
  return { rows, errors };
}

function readCurated() {
  const curated = new Map();
  let text = "";
  try {
    text = readFileSync(CURATED, "utf8");
  } catch {
    return curated;
  }
  for (const line of text.split(/\r?\n/)) {
    if (!line || line.startsWith("#")) continue;
    const [word, pinyin, score] = line.split("\t");
    if (word && pinyin) curated.set(word.trim(), { pinyin: pinyin.trim(), score: Number(score) || 1000 });
  }
  return curated;
}

function readCorpus(path) {
  const map = new Map();
  const text = readFileSync(path, "utf8");
  for (const line of text.split(/\r?\n/)) {
    if (!line) continue;
    const cols = line.split("\t");
    if (cols.length < 2) continue;
    const word = cols[0];
    if (!map.has(word)) {
      const score = Number(cols[2]);
      map.set(word, { pinyin: cols[1], score: Number.isFinite(score) ? score : 0 });
    }
  }
  return map;
}

function lettersFor(word, digits, pinyin) {
  const syllables = pinyin.split("'").map((s) => s.trim()).filter(Boolean);
  if (!syllables.length) return null;
  const initials = syllables.map((s) => s[0]).join("");
  const full = syllables.join("");
  const candidates = [initials, full];
  for (let i = 2; i < full.length; i++) candidates.push(full.slice(0, i));
  for (const candidate of candidates) {
    if (toDigits(candidate) === digits) return candidate;
  }
  return null;
}

function build(corpusPath) {
  const { rows, errors } = readAbbrev();
  if (errors.length) {
    for (const error of errors) console.error(error);
    throw new Error(`${errors.length} malformed t9-abbrev row(s)`);
  }
  const curated = readCurated();
  const corpus = readCorpus(corpusPath);
  const groups = new Map();
  const stats = { total: rows.length, resolved: 0, skipped: [], lettersByDigits: 0 };
  const seen = new Set();

  for (const { digits, word } of rows) {
    const info = curated.get(word) ?? corpus.get(word);
    if (!info) {
      stats.skipped.push({ digits, word, reason: "no pinyin" });
      continue;
    }
    const letters = lettersFor(word, digits, info.pinyin);
    if (!letters) {
      stats.skipped.push({ digits, word, reason: `pinyin ${info.pinyin} does not encode ${digits}` });
      continue;
    }
    if (!/^[a-z]{2,24}$/.test(letters)) {
      stats.skipped.push({ digits, word, reason: `letters for ${word} (${letters}) outside [a-z]{2,24}` });
      continue;
    }
    const score = curated.has(word) ? curated.get(word).score : info.score;
    const freq = curated.has(word) ? Math.max(1, Math.round(score)) : Math.max(1, Math.round(Math.max(0, -score) * 100));
    const dedupe = `${letters}\t${word}`;
    if (seen.has(dedupe)) continue;
    seen.add(dedupe);
    if (!groups.has(letters)) groups.set(letters, []);
    groups.get(letters).push({ word, freq });
    stats.resolved++;
    stats.lettersByDigits = groups.size;
  }

  const lines = [];
  const keys = [...groups.keys()].sort();
  for (const letters of keys) {
    const entries = groups.get(letters)
      .sort((a, b) => b.freq - a.freq || a.word.length - b.word.length || a.word.localeCompare(b.word))
      .slice(0, MAX_PER_KEY);
    for (const { word, freq } of entries) lines.push(`${letters}\t${word}\t${freq}`);
  }
  return { text: lines.join("\n") + (lines.length ? "\n" : ""), stats, groups };
}

function main() {
  const args = process.argv.slice(2);
  const write = args.includes("--write");
  const check = args.includes("--check");
  const verbose = args.includes("--verbose");
  if (write === check) {
    console.error("usage: node tools/gen_26key_abbrev.mjs --write|--check [--corpus path] [--verbose]");
    return 2;
  }
  const corpusArg = args.indexOf("--corpus");
  const corpusPath = corpusArg >= 0 ? resolve(args[corpusArg + 1]) : DEFAULT_CORPUS;

  let result;
  try {
    result = build(corpusPath);
  } catch (error) {
    console.error(`gen_26key_abbrev: ${error.message}`);
    return 1;
  }
  const { text, stats, groups } = result;
  const coverage = stats.total ? stats.resolved / stats.total : 0;
  const summary = `abbrev-letters: ${stats.resolved}/${stats.total} rows (${(coverage * 100).toFixed(1)}%), ${groups.size} keys`;
  if (write) {
    mkdirSync(dirname(OUT), { recursive: true });
    writeFileSync(OUT, text, "utf8");
    console.log(`${summary} -> ${OUT}`);
  } else {
    let current = "";
    try {
      current = readFileSync(OUT, "utf8");
    } catch {
      console.log(`MISSING: ${OUT}`);
      return 1;
    }
    if (current !== text) {
      console.log(`STALE: ${OUT} differs from generator output; run --write`);
      return 1;
    }
    console.log(`OK: ${summary}`);
  }
  if (stats.skipped.length) {
    const byReason = new Map();
    for (const item of stats.skipped) byReason.set(item.reason, (byReason.get(item.reason) ?? 0) + 1);
    for (const [reason, count] of byReason) console.log(`skipped ${count}: ${reason}`);
    if (verbose) for (const item of stats.skipped) console.log(`  ${item.digits}\t${item.word}\t${item.reason}`);
  }
  return 0;
}

process.exitCode = main();
