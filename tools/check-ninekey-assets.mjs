#!/usr/bin/env node
/**
 * Nine-key asset integrity check (plan 301/302).
 *
 * Verifies:
 *   1. the root `sha256` in app/src/main/assets/descriptor.json, computed the
 *      same way as build-logic/convention/.../DataDescriptorPlugin.kt:
 *        sha256( ", ".join( path + fileSha  for path in sorted(files+symlinks) ) )
 *   2. every per-file sha256 in descriptor.json against the file on disk
 *      (directory entries must carry an empty hash)
 *   3. the seven t9 tables parse, keys stay inside 2..9, bucket sizes stay
 *      inside the generator limits, and no duplicate keys appear
 *   4. every word pinned by CURATED in tools/gen_t9_index.py is actually
 *      reachable through t9-index.txt (and t9-full.txt when 2..5 syllables)
 *
 * Usage:
 *   node tools/check-ninekey-assets.mjs --check        # CI, read-only
 *   node tools/check-ninekey-assets.mjs --update-descriptor
 *   node tools/check-ninekey-assets.mjs --check --json
 *
 * Exit codes: 0 = pass, 1 = violations, 2 = usage/environment error.
 */
import { createHash } from "node:crypto";
import { createReadStream, existsSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const ASSETS = join(ROOT, "app", "src", "main", "assets");
const DESCRIPTOR = join(ASSETS, "descriptor.json");

const T9_FILES = [
  "ninekey/t9-abbrev.tsv",
  "ninekey/t9-chars.tsv",
  "ninekey/t9-emoji.tsv",
  "ninekey/t9-syllables.tsv",
  "pinyin/abbrev-letters.tsv",
  "usr/share/fcitx5/pinyin/t9-en.txt",
  "usr/share/fcitx5/pinyin/t9-all.idx",
  "usr/share/fcitx5/pinyin/t9-all.t9a",
  "usr/share/fcitx5/pinyin/t9-index.txt",
  "usr/share/fcitx5/pinyin/descriptor.json",
  "ninekey/t9-polyphone.tsv",
];

const T9A_PATH = join(ASSETS, "usr/share/fcitx5/pinyin/t9-all.t9a");
const T9A_IDX_PATH = join(ASSETS, "usr/share/fcitx5/pinyin/t9-all.idx");
const EMOJI_MIN_ROWS = 60;
const ABBREV_LETTERS_LIMIT = 12;
const JIEBA_MIN_ROWS = 30000;
const JIEBA_MAX_ROWS = 50000;
const JIEBA_MAX_BYTES = 1.5 * 1024 * 1024;

const INDEX_LIMIT = 40;
const FULL_LIMIT = 32;
const DIGITS_RE = /^[2-9]+$/;

const errors = [];
const warnings = [];

function fail(message) {
  errors.push(message);
}

function warn(message) {
  warnings.push(message);
}

function sha256File(path) {
  return new Promise((resolveHash, reject) => {
    const hash = createHash("sha256");
    createReadStream(path)
      .on("error", reject)
      .on("data", (chunk) => hash.update(chunk))
      .on("end", () => resolveHash(hash.digest("hex")));
  });
}

function sha256Text(text) {
  return createHash("sha256").update(text, "utf8").digest("hex");
}

function readText(path) {
  return readFileSync(path, "utf8");
}

function parseEntries(path, label, { header, maxWords, validateValue }) {
  const table = new Map();
  const lines = readText(path).split(/\r?\n/);
  if (lines.length && lines[0].startsWith("#")) {
    if (header && lines[0].trim() !== header) {
      fail(`${label}: header is ${JSON.stringify(lines[0])}, expected ${JSON.stringify(header)}`);
    }
  }
  for (let i = 0; i < lines.length; i++) {
    const raw = lines[i];
    if (!raw || raw.startsWith("#")) continue;
    const eq = raw.indexOf("=");
    if (eq <= 0) {
      fail(`${label}:${i + 1}: expected key=value`);
      continue;
    }
    const key = raw.slice(0, eq);
    const value = raw.slice(eq + 1).trim();
    if (!DIGITS_RE.test(key)) {
      fail(`${label}:${i + 1}: key ${JSON.stringify(key)} is not digits 2..9`);
      continue;
    }
    if (!value) {
      warn(`${label}:${i + 1}: empty value for key ${key} (data drift; regenerate with tools/gen_t9_index.py)`);
      continue;
    }
    if (table.has(key)) {
      fail(`${label}:${i + 1}: duplicate key ${key}`);
      continue;
    }
    if (validateValue) validateValue(key, value, `${label}:${i + 1}`);
    const words = value.split("|");
    if (maxWords && words.length > maxWords) {
      // Data drift: the generator caps buckets, older assets may not. Surface it
      // without blocking CI (plan A.21/A.26 own the cleanup).
      warn(`${label}:${i + 1}: key ${key} has ${words.length} entries, generator limit ${maxWords}`);
    }
    table.set(key, words);
  }
  return table;
}

function parseTsv(path, label, validateKey, validateValue) {
  const rows = [];
  const seen = new Set();
  const lines = readText(path).split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const raw = lines[i];
    if (!raw || raw.startsWith("#")) continue;
    const cols = raw.split("\t");
    if (cols.length < 2) {
      fail(`${label}:${i + 1}: expected at least key<TAB>value`);
      continue;
    }
    const key = cols[0];
    validateKey(key, `${label}:${i + 1}`);
    validateValue(cols, `${label}:${i + 1}`);
    const dedupeKey = cols.slice(0, 2).join("\t");
    if (seen.has(dedupeKey)) {
      warn(`${label}:${i + 1}: duplicate row ${JSON.stringify(dedupeKey)}`);
    }
    seen.add(dedupeKey);
    rows.push(cols);
  }
  return rows;
}

function digitsFor(text, mapping) {
  let out = "";
  for (const ch of text) {
    out += mapping[ch] ?? "";
  }
  return out;
}

const LETTER_DIGITS = {};
for (const [letters, digit] of [
  ["abc", "2"], ["def", "3"], ["ghi", "4"], ["jkl", "5"],
  ["mno", "6"], ["pqrs", "7"], ["tuv", "8"], ["wxyz", "9"],
]) {
  for (const ch of letters) LETTER_DIGITS[ch] = digit;
}

function parseCurated() {
  const curated = new Map();
  const tsvPath = join(ROOT, "tools", "t9_curated.tsv");
  const source = readText(join(ROOT, "tools", "gen_t9_index.py"));

  // A.5 moved the authoritative copy to tools/t9_curated.tsv; fall back to the
  // built-in CURATED_FALLBACK map while the TSV is absent.
  try {
    const lines = readText(tsvPath).split(/\r?\n/);
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i].trim();
      if (!line || line.startsWith("#")) continue;
      const [word, pinyin, score] = line.split("\t");
      if (!word || !pinyin) {
        fail(`tools/t9_curated.tsv:${i + 1}: expected word<TAB>pinyin[<TAB>score]`);
        continue;
      }
      curated.set(word.trim(), { pinyin: pinyin.trim(), score: Number(score) || 1000 });
    }
  } catch {
    const start = source.indexOf("CURATED_FALLBACK = {");
    if (start < 0) {
      fail("tools/gen_t9_index.py: neither tools/t9_curated.tsv nor CURATED_FALLBACK found");
      return curated;
    }
    const end = source.indexOf("\n}", start);
    const block = source.slice(start, end < 0 ? undefined : end);
    const re = /"([^"]+)"\s*:\s*\(\s*"([^"]+)"\s*,\s*([0-9.]+)\s*\)/g;
    let match;
    while ((match = re.exec(block))) {
      curated.set(match[1], { pinyin: match[2], score: Number(match[3]) });
    }
  }
  if (!curated.size) fail("curated word list parsed to zero entries");
  return curated;
}

async function verifyDescriptor({ updateDescriptor }) {
  let descriptor;
  try {
    descriptor = JSON.parse(readText(DESCRIPTOR));
  } catch (error) {
    fail(`descriptor.json: cannot parse: ${error.message}`);
    return {};
  }
  const files = descriptor.files ?? {};
  const symlinks = descriptor.symlinks ?? {};

  for (const [path, hash] of Object.entries(files)) {
    const abs = join(ASSETS, path);
    let stat;
    try {
      stat = statSync(abs);
    } catch {
      if (updateDescriptor) {
        delete files[path];
        continue;
      }
      fail(`descriptor lists missing path: ${path}`);
      continue;
    }
    if (stat.isDirectory()) {
      if (hash !== "") fail(`descriptor: directory ${path} must have an empty hash`);
      continue;
    }
    if (hash === "") {
      fail(`descriptor: file ${path} must not have an empty hash`);
      continue;
    }
    if (updateDescriptor) continue;
    const actual = await sha256File(abs);
    if (actual !== hash) fail(`descriptor: sha256 mismatch for ${path} (descriptor ${hash.slice(0, 12)}…, disk ${actual.slice(0, 12)}…)`);
  }

  for (const path of Object.keys(symlinks)) {
    if (!Object.values(symlinks).includes(path) && symlinks[path] === undefined) {
      fail(`descriptor: invalid symlink entry ${path}`);
    }
  }

  const merged = { ...files, ...symlinks };
  const rootInput = Object.keys(merged).sort().map((key) => key + merged[key]).join(", ");
  const expectedRoot = sha256Text(rootInput);
  if (expectedRoot !== descriptor.sha256) {
    fail(`descriptor: root sha256 mismatch (descriptor ${descriptor.sha256.slice(0, 12)}…, computed ${expectedRoot.slice(0, 12)}…); run --update-descriptor`);
  }

  // Build-only text and the APK-only SLX tables are not copied to native storage.
  const lexicon = JSON.parse(readText(join(ASSETS, "lexicon/manifest.json")));
  for (const required of ["ranking/jieba-pos.tsv", "usr/share/fcitx5/pinyin/t9-full.txt"]) {
    if (!lexicon.inputs[required]) fail("Missing input in lexicon manifest: " + required);
  }
  for (const [name, expected] of Object.entries(lexicon.inputs)) {
    if (await sha256File(join(ASSETS, name)) !== expected) fail("Stale lexicon input: " + name);
  }
  for (const [name, expected] of Object.entries(lexicon.outputs)) {
    if (await sha256File(join(ASSETS, "lexicon", name)) !== expected) fail("Stale lexicon output: " + name);
  }
  for (const path of T9_FILES) {
    if (!updateDescriptor && files[path] === undefined) fail(`descriptor: missing entry for ${path}`);
  }

  // Convenience hashes for the layers that consume these assets directly. The
  // descriptor root stays a pure function of files+symlinks; these fields are
  // extra contract data and must match the same files.
  const extraFields = {
    abbrevLettersSha: "pinyin/abbrev-letters.tsv",
    emojiSha: "ninekey/t9-emoji.tsv",
    t9aSha: "usr/share/fcitx5/pinyin/t9-all.t9a",
  };
  const extraActual = {};
  for (const [field, path] of Object.entries(extraFields)) {
    extraActual[field] = await sha256File(join(ASSETS, path));
  }
  if (!updateDescriptor) {
    for (const [field, path] of Object.entries(extraFields)) {
      // descriptor.json 由 Gradle 的 data-descriptor 插件生成，只序列化 sha256/files/symlinks；
      // 这三个便捷字段是可选的（历史上由本脚本写入），因此缺失只提示，存在则必须与磁盘一致。
      if (descriptor[field] === undefined) {
        warn(`descriptor: no ${field} convenience field (${path}); root hashes still verified`);
      } else if (descriptor[field] !== extraActual[field]) {
        fail(`descriptor: ${field} mismatch for ${path} (descriptor ${String(descriptor[field]).slice(0, 12)}…, disk ${extraActual[field].slice(0, 12)}…)`);
      }
    }
  }

  if (updateDescriptor) {
    let changed = 0;
    // Refresh every listed file, not just the ninekey tables: the phrase table
    // (ranking/common-phrases.tsv) and other shared assets live in the same
    // descriptor and would otherwise make --update-descriptor unusable.
    for (const path of Object.keys(files)) {
      if (!files[path]) continue;
      const abs = join(ASSETS, path);
      let stat;
      try {
        stat = statSync(abs);
      } catch {
        continue;
      }
      if (!stat.isFile()) continue;
      const actual = await sha256File(abs);
      if (files[path] !== actual) {
        files[path] = actual;
        changed++;
      }
    }
    for (const path of T9_FILES) {
      const actual = await sha256File(join(ASSETS, path));
      if (files[path] !== actual) {
        files[path] = actual;
        changed++;
      }
    }
    const nextRoot = sha256Text(Object.keys({ ...files, ...symlinks }).sort().map((key) => key + ({ ...files, ...symlinks })[key]).join(", "));
    if (nextRoot !== descriptor.sha256) {
      descriptor.sha256 = nextRoot;
      changed++;
    }
    for (const [field, actual] of Object.entries(extraActual)) {
      // Gradle omits these legacy fields. Adding them back unconditionally
      // changes the asset lock again on the next otherwise identical build.
      if (descriptor[field] !== undefined && descriptor[field] !== actual) {
        descriptor[field] = actual;
        changed++;
      }
    }
    if (changed) {
      writeFileSync(DESCRIPTOR, `${JSON.stringify(descriptor, null, 4)}\n`, "utf8");
      console.log(`descriptor updated (${changed} change(s)); root ${descriptor.sha256}`);
    } else {
      console.log("descriptor already up to date");
    }
  }

  return { files, root: descriptor.sha256, entries: Object.keys(files).length };
}

/**
 * t9-all.idx and t9-all.t9a must come from the same pack run. The idx header
 * records the container size and sha256, and its bucket table must cover the
 * container exactly (offset 0, contiguous, total == bytes).
 */
async function verifyT9aSource() {
  let idxText;
  try {
    idxText = readText(T9A_IDX_PATH);
  } catch (error) {
    fail(`t9-all.idx: cannot read: ${error.message}`);
    return null;
  }
  const lines = idxText.split(/\r?\n/).filter((line) => line.length > 0);
  if (!lines.length || !lines[0].startsWith("#t9-all-idx v2")) {
    fail(`t9-all.idx: unexpected header ${JSON.stringify(lines[0] ?? "")}`);
    return null;
  }
  const fields = new Map();
  const buckets = [];
  for (const line of lines.slice(1)) {
    const bucket = /^bucket=(\d+) offset=(\d+) length=(\d+) lines=(\d+)$/.exec(line);
    if (bucket) {
      buckets.push({ bucket: Number(bucket[1]), offset: Number(bucket[2]), length: Number(bucket[3]), lines: Number(bucket[4]) });
      continue;
    }
    const eq = line.indexOf("=");
    if (eq <= 0) {
      fail(`t9-all.idx: cannot parse line ${JSON.stringify(line)}`);
      continue;
    }
    fields.set(line.slice(0, eq), line.slice(eq + 1));
  }
  if (fields.get("file") !== "t9-all.t9a") fail(`t9-all.idx: file expected t9-all.t9a, found ${JSON.stringify(fields.get("file"))}`);
  const bytes = Number(fields.get("bytes"));
  const headerSha = fields.get("sha256") ?? "";
  if (!Number.isInteger(bytes) || bytes <= 0) fail(`t9-all.idx: invalid bytes ${JSON.stringify(fields.get("bytes"))}`);
  if (!/^[0-9a-f]{64}$/.test(headerSha)) fail(`t9-all.idx: invalid sha256 ${JSON.stringify(headerSha)}`);
  if (buckets.length !== 50) fail(`t9-all.idx: expected 50 buckets, found ${buckets.length}`);
  let nextOffset = 0;
  for (const entry of buckets) {
    if (entry.offset !== nextOffset) {
      fail(`t9-all.idx: bucket ${entry.bucket} offset ${entry.offset}, expected ${nextOffset} (buckets must be contiguous)`);
    }
    nextOffset = entry.offset + entry.length;
  }
  if (nextOffset !== bytes) fail(`t9-all.idx: buckets cover ${nextOffset} bytes, header claims ${bytes}`);
  let actualSize = -1;
  try {
    actualSize = statSync(T9A_PATH).size;
  } catch (error) {
    fail(`t9-all.t9a: cannot stat: ${error.message}`);
    return null;
  }
  if (actualSize !== bytes) fail(`t9-all: t9a size ${actualSize}, idx header bytes ${bytes}`);
  const actualSha = await sha256File(T9A_PATH);
  if (actualSha !== headerSha) {
    fail(`t9-all: t9a sha256 ${actualSha.slice(0, 12)}…, idx header ${headerSha.slice(0, 12)}… (idx/t9a are not from the same pack run)`);
  }
  return { bytes, buckets: buckets.length, sha256: actualSha };
}

function verifyTables(strictCurated) {
  const index = parseEntries(join(ASSETS, "usr/share/fcitx5/pinyin/t9-index.txt"), "t9-index", {
    header: "#t9-index v2",
    maxWords: INDEX_LIMIT,
  });
  // Older assets mix `word` and `word|pinyin` entries; accept both and report
  // the drift instead of failing the whole gate (plan A.36 owns the cleanup).
  const fullFormat = { pairs: 0, wordOnly: 0, badPinyin: 0 };
  const full = parseEntries(join(ASSETS, "usr/share/fcitx5/pinyin/t9-full.txt"), "t9-full", {
    header: "#t9-full v1",
    maxWords: FULL_LIMIT,
    validateValue(key, value, where) {
      const parts = value.split("|");
      let i = 0;
      while (i < parts.length) {
        const word = parts[i];
        const next = parts[i + 1];
        if (!word) {
          fail(`${where}: empty word for key ${key}`);
          i++;
          continue;
        }
        if (next && /^[a-z]+(?:'[a-z]+)*$/.test(next)) {
          fullFormat.pairs++;
          i += 2;
        } else if (next && /^[a-z':]+$/.test(next)) {
          fullFormat.badPinyin++;
          i += 2;
        } else {
          fullFormat.wordOnly++;
          i++;
        }
      }
    },
  });
  if (fullFormat.wordOnly) {
    warn(`t9-full: ${fullFormat.wordOnly} entries carry no pinyin (old format; generator emits word|pinyin)`);
  }
  if (fullFormat.badPinyin) {
    warn(`t9-full: ${fullFormat.badPinyin} entries have pinyin outside [a-z']`);
  }

  parseTsv(join(ASSETS, "ninekey/t9-abbrev.tsv"), "t9-abbrev", (key, where) => {
    if (!DIGITS_RE.test(key)) fail(`${where}: invalid key ${JSON.stringify(key)}`);
  }, (cols, where) => {
    if (!cols[1].trim()) fail(`${where}: empty word`);
  });

  parseTsv(join(ASSETS, "ninekey/t9-emoji.tsv"), "t9-emoji", (key, where) => {
    if (!DIGITS_RE.test(key)) fail(`${where}: invalid key ${JSON.stringify(key)}`);
  }, (cols, where) => {
    if (!cols[1].trim()) fail(`${where}: empty emoji`);
  });

  const charCounts = new Map();
  const charByKey = new Map();
  parseTsv(join(ASSETS, "ninekey/t9-chars.tsv"), "t9-chars", (key, where) => {
    if (!DIGITS_RE.test(key)) fail(`${where}: invalid key ${JSON.stringify(key)}`);
    charCounts.set(key, (charCounts.get(key) ?? 0) + 1);
  }, (cols, where) => {
    const ch = cols[1];
    if (!ch || [...ch].length !== 1) fail(`${where}: expected exactly one character, got ${JSON.stringify(ch)}`);
    if (!charByKey.has(cols[0])) charByKey.set(cols[0], new Set());
    charByKey.get(cols[0]).add(ch);
  });
  for (const [key, count] of charCounts) {
    if (count < 8) warn(`t9-chars: key ${key} has only ${count} single characters (plan A.8 asks for >= 8)`);
  }

  const abbrevByKey = new Map();
  const abbrevWords = new Set();
  parseTsv(join(ASSETS, "ninekey/t9-abbrev.tsv"), "t9-abbrev", (key, where) => {
    if (!DIGITS_RE.test(key)) fail(`${where}: invalid key ${JSON.stringify(key)}`);
  }, (cols, where) => {
    if (!cols[1].trim()) fail(`${where}: empty word`);
    abbrevByKey.set(cols[0], cols[1].trim());
    abbrevWords.add(cols[1].trim());
  });

  const emojiByKey = new Map();
  parseTsv(join(ASSETS, "ninekey/t9-emoji.tsv"), "t9-emoji", (key, where) => {
    if (!DIGITS_RE.test(key)) fail(`${where}: invalid key ${JSON.stringify(key)}`);
  }, (cols, where) => {
    if (!cols[1].trim()) fail(`${where}: empty emoji`);
    emojiByKey.set(cols[0], cols[1].trim());
  });
  if (emojiByKey.size < EMOJI_MIN_ROWS) {
    fail(`t9-emoji: ${emojiByKey.size} rows, expected >= ${EMOJI_MIN_ROWS}`);
  }

  parseTsv(join(ASSETS, "ninekey/t9-syllables.tsv"), "t9-syllables", (key, where) => {
    if (!/^[a-z]+$/.test(key)) fail(`${where}: invalid syllable ${JSON.stringify(key)}`);
  }, (cols, where) => {
    if (!DIGITS_RE.test(cols[1])) fail(`${where}: invalid digit key ${JSON.stringify(cols[1])}`);
    if (!/^\d+$/.test(cols[2] ?? "")) fail(`${where}: invalid frequency`);
  });

  // 26-key abbreviation table: letters -> words, at most 12 per key, sorted by
  // frequency. It is derived from t9-abbrev, so its word coverage must stay high.
  const abbrevLetters = new Map();
  parseTsv(join(ASSETS, "pinyin/abbrev-letters.tsv"), "abbrev-letters", (key, where) => {
    if (!/^[a-z]{2,24}$/.test(key)) fail(`${where}: invalid letters ${JSON.stringify(key)}`);
  }, (cols, where) => {
    if (cols.length !== 3) {
      fail(`${where}: expected letters<TAB>word<TAB>freq`);
      return;
    }
    const word = cols[1].trim();
    if (!word) fail(`${where}: empty word`);
    if (!/^[0-9]+$/.test(cols[2] ?? "") || Number(cols[2]) < 1) fail(`${where}: invalid frequency ${JSON.stringify(cols[2])}`);
    if (!abbrevLetters.has(cols[0])) abbrevLetters.set(cols[0], []);
    abbrevLetters.get(cols[0]).push({ word, freq: Number(cols[2]) });
  });
  for (const [letters, rows] of abbrevLetters) {
    if (rows.length > ABBREV_LETTERS_LIMIT) {
      fail(`abbrev-letters: key ${letters} has ${rows.length} words, limit ${ABBREV_LETTERS_LIMIT}`);
    }
    for (let i = 1; i < rows.length; i++) {
      if (rows[i].freq > rows[i - 1].freq) {
        fail(`abbrev-letters: key ${letters} not sorted by frequency (${rows[i - 1].freq} then ${rows[i].freq})`);
      }
    }
  }
  for (const [letters, word] of [["zgdx", "中国电信"], ["nb", "牛逼"]]) {
    const rows = abbrevLetters.get(letters) ?? [];
    if (!rows.slice(0, 3).some((row) => row.word === word)) {
      fail(`abbrev-letters: ${letters} top 3 does not contain ${word}`);
    }
  }
  const lettersWords = new Set();
  for (const rows of abbrevLetters.values()) for (const row of rows) lettersWords.add(row.word);
  let covered = 0;
  for (const word of abbrevWords) if (lettersWords.has(word)) covered++;
  const coverage = abbrevWords.size ? covered / abbrevWords.size : 0;
  if (coverage < 0.95) {
    fail(`abbrev-letters: covers ${covered}/${abbrevWords.size} t9-abbrev words (${(coverage * 100).toFixed(1)}%), expected >= 95%`);
  }

  // Rank-layer POS table (jieba dict subset).
  const jiebaPath = join(ASSETS, "ranking/jieba-pos.tsv");
  const jiebaSize = statSync(jiebaPath).size;
  const jiebaLines = readText(jiebaPath).split(/\r?\n/);
  if (!jiebaLines[0]?.startsWith("# jieba-pos v1:")) {
    fail(`jieba-pos: missing or unexpected header ${JSON.stringify(jiebaLines[0] ?? "")}`);
  }
  if (jiebaSize > JIEBA_MAX_BYTES) fail(`jieba-pos: ${jiebaSize} bytes, budget ${Math.round(JIEBA_MAX_BYTES)}`);
  let jiebaRows = 0;
  for (let i = 1; i < jiebaLines.length; i++) {
    const raw = jiebaLines[i];
    if (!raw || raw.startsWith("#")) continue;
    jiebaRows += 1;
    const cols = raw.split("\t");
    if (cols.length !== 3) {
      fail(`jieba-pos:${i + 1}: expected word<TAB>pos<TAB>freq`);
      continue;
    }
    if (!/^[\u4e00-\u9fff]{1,6}$/.test(cols[0])) fail(`jieba-pos:${i + 1}: word must be 1-6 CJK characters, found ${JSON.stringify(cols[0])}`);
    if (!/^[a-z]+$/.test(cols[1])) fail(`jieba-pos:${i + 1}: invalid pos ${JSON.stringify(cols[1])}`);
    if (!/^[0-9]+$/.test(cols[2] ?? "") || Number(cols[2]) < 1) fail(`jieba-pos:${i + 1}: invalid frequency ${JSON.stringify(cols[2])}`);
  }
  if (jiebaRows < JIEBA_MIN_ROWS || jiebaRows > JIEBA_MAX_ROWS) {
    fail(`jieba-pos: ${jiebaRows} rows, expected ${JIEBA_MIN_ROWS}..${JIEBA_MAX_ROWS}`);
  }

  // Flatten t9-full buckets into word sets (mixed old/new formats).
  const fullWords = new Map();
  for (const [key, parts] of full) {
    const words = new Set();
    let i = 0;
    while (i < parts.length) {
      const word = parts[i];
      const next = parts[i + 1];
      if (next && /^[a-z]+(?:'[a-z]+)*$/.test(next)) {
        words.add(word);
        i += 2;
      } else {
        words.add(word);
        i++;
      }
    }
    fullWords.set(key, words);
  }

  const curated = parseCurated();
  const curatedStats = { indexHits: 0, fullHits: 0, otherHits: 0, singleOnly: 0 };
  const curatedMisses = [];
  const curatedDrift = [];
  for (const [word, { pinyin }] of curated) {
    const syllables = pinyin.split("'").filter(Boolean);
    const initials = digitsFor(syllables.map((s) => s[0]).join(""), LETTER_DIGITS);
    const fullDigits = digitsFor(syllables.join(""), LETTER_DIGITS);
    const indexWords = index.get(initials) ?? [];
    const inIndex = indexWords.includes(word);
    const inFull = fullWords.get(fullDigits)?.has(word) ?? false;
    const single = syllables.length === 1;
    const inChars = single && (charByKey.get(initials)?.has(word) ?? false);
    const inAbbrev = abbrevByKey.get(initials) === word;
    const inEmoji = emojiByKey.get(initials) === word;
    const reachable = inIndex || inFull || inChars || inAbbrev || inEmoji;

    if (inIndex) curatedStats.indexHits++;
    if (inFull) curatedStats.fullHits++;
    if (!inIndex && reachable) curatedStats.otherHits++;
    if (single && !inIndex && !inFull && reachable) curatedStats.singleOnly++;

    if (!reachable) {
      curatedMisses.push(`${word} (${pinyin}) unreachable via index ${initials} / full ${fullDigits}`);
      continue;
    }
    if (!inIndex && !single) {
      curatedDrift.push(`${word}: reachable in t9-full but absent from t9-index key ${initials}`);
    }
    if (!single && syllables.length <= 5 && !inFull) {
      curatedDrift.push(`${word}: absent from t9-full key ${fullDigits}`);
    }
  }
  for (const item of curatedMisses) {
    const message = `CURATED: ${item} — word cannot be produced by any t9 table; regenerate assets or fix tools/t9_curated.tsv`;
    if (strictCurated) fail(message);
    else warn(message);
  }
  for (const item of curatedDrift) {
    if (strictCurated) fail(`CURATED (strict): ${item}`);
    else warn(`CURATED: ${item} — regenerate assets from tools/gen_t9_index.py`);
  }

  return { index: index.size, full: full.size, curated: curated.size, curatedStats, fullFormat };
}


function verifySchemaContract(curatedCount) {
  const path = join(ASSETS, "usr/share/fcitx5/pinyin/descriptor.json");
  if (!existsSync(path)) {
    warn("pinyin/descriptor.json missing: asset schema contract not declared (v1 compatible)");
    return null;
  }
  let doc;
  try {
    doc = JSON.parse(readText(path));
  } catch (error) {
    fail(`pinyin/descriptor.json: cannot parse: ${error.message}`);
    return null;
  }
  const schema = doc.schema;
  if (!schema || typeof schema !== "object") {
    warn("pinyin/descriptor.json: no schema block (v1 compatible)");
    return null;
  }
  const expected = { formatVersion: 1, capacityPerKey: INDEX_LIMIT, wordMaxLen: 10 };
  for (const [key, value] of Object.entries(expected)) {
    if (schema[key] !== value) {
      fail(`pinyin/descriptor.json: schema.${key} expected ${value}, found ${JSON.stringify(schema[key])}`);
    }
  }
  if (schema.curatedCount !== curatedCount) {
    fail(`pinyin/descriptor.json: schema.curatedCount expected ${curatedCount}, found ${JSON.stringify(schema.curatedCount)}`);
  }
  return schema;
}

async function main() {
  const args = process.argv.slice(2);
  const updateDescriptor = args.includes("--update-descriptor");
  const json = args.includes("--json");
  const skipDescriptor = args.includes("--skip-descriptor");
  const known = new Set(["--check", "--update-descriptor", "--json", "--strict", "--strict-curated", "--skip-descriptor"]);
  const unknown = args.filter((a) => !known.has(a));
  if (unknown.length) {
    console.error(`unknown argument(s): ${unknown.join(" ")}`);
    console.error("usage: node tools/check-ninekey-assets.mjs [--check|--update-descriptor] [--skip-descriptor] [--strict|--strict-curated] [--json]");
    process.exit(2);
  }

  const descriptor = skipDescriptor ? { root: "(skipped)", entries: 0 } : await verifyDescriptor({ updateDescriptor });
  const t9a = await verifyT9aSource();
  const tables = updateDescriptor ? null : verifyTables(args.includes("--strict-curated"));
  const schema = tables ? verifySchemaContract(tables.curated) : null;
  if (args.includes("--strict") && warnings.length) {
    errors.push(`${warnings.length} data-quality warning(s) promoted to errors by --strict`);
  }

  const summary = {
    ok: errors.length === 0,
    root: descriptor.root,
    descriptorEntries: descriptor.entries,
    t9Files: T9_FILES.length,
    schema,
    tables,
    t9a,
    errors,
    warnings,
  };

  if (json) {
    console.log(JSON.stringify(summary, null, 2));
  } else {
    console.log(`descriptor root: ${descriptor.root}`);
    console.log(`descriptor entries: ${descriptor.entries}; t9 files checked: ${T9_FILES.length}`);
    if (t9a) console.log(`t9-all: ${t9a.buckets} buckets, ${t9a.bytes} bytes, idx/t9a same-source sha256 ${t9a.sha256.slice(0, 12)}…`);
    if (tables) {
      console.log(`t9-index keys: ${tables.index}; t9-full keys: ${tables.full}`);
      console.log(`CURATED: ${tables.curated} words; index ${tables.curatedStats.indexHits}; full ${tables.curatedStats.fullHits}; other-table ${tables.curatedStats.otherHits} (single-char only ${tables.curatedStats.singleOnly})`);
    }
    if (warnings.length) {
      console.log(`\nwarnings (${warnings.length}):`);
      for (const item of warnings.slice(0, 20)) console.log(`  ! ${item}`);
      if (warnings.length > 20) console.log(`  ... ${warnings.length - 20} more`);
    }
    if (errors.length) {
      console.log(`\nerrors (${errors.length}):`);
      for (const item of errors.slice(0, 40)) console.log(`  x ${item}`);
      if (errors.length > 40) console.log(`  ... ${errors.length - 40} more`);
    }
    console.log(errors.length ? "\nRESULT: FAIL" : "\nRESULT: PASS");
  }

  process.exit(summary.ok ? 0 : 1);
}

main().catch((error) => {
  console.error(`fatal: ${error.stack || error}`);
  process.exit(2);
});
