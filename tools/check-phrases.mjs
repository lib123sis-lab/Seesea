#!/usr/bin/env node
/**
 * `assets/ranking/common-phrases.tsv` gate.
 *
 * The table is `letters<TAB>phrase` (full pinyin, lowercase, no separators; no
 * header, UTF-8, LF).  `CommonPhrases` reads it once and keeps at most four
 * words per pinyin in file order, so the file must stay sorted and unique:
 * a duplicate key would silently shadow the second entry, and an unsorted file
 * makes the "file order is priority" claim impossible to review.
 *
 * Checks:
 *   * every non-empty line has exactly two TAB-separated columns;
 *   * letters are `[a-z]+` (full pinyin, no tones/separators);
 *   * the phrase contains only CJK ideographs (U+4E00..U+9FFF);
 *   * letters strictly increase (monotonic, so no duplicate keys);
 *   * at least MIN_ROWS rows (the table is a curated prior, not a word list).
 *
 * Usage:
 *   node tools/check-phrases.mjs [--verbose]
 *
 * Exit codes: 0 all checks pass, 1 a check failed, 2 the file is missing.
 */
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const PATH = resolve(ROOT, "app/src/main/assets/ranking/common-phrases.tsv");
const MIN_ROWS = 500;
const LETTERS = /^[a-z]+$/;
const CJK = /^[\u4e00-\u9fff]+$/;

const verbose = process.argv.includes("--verbose");
for (const arg of process.argv.slice(2)) {
    if (arg !== "--verbose") {
        console.error(`error: unknown argument ${arg}`);
        console.error("usage: node tools/check-phrases.mjs [--verbose]");
        process.exit(2);
    }
}

let text;
try {
    text = readFileSync(PATH, "utf8");
} catch (error) {
    console.error(`common-phrases: cannot read ${PATH}: ${error.message}`);
    process.exit(2);
}

const errors = [];
let rows = 0;
let previous = "";
for (const [index, raw] of text.split(/\r?\n/).entries()) {
    if (raw.trim() === "") continue;
    rows += 1;
    const line = index + 1;
    const parts = raw.split("\t");
    if (parts.length !== 2) {
        errors.push(`line ${line}: expected 2 TAB-separated columns, found ${parts.length}`);
        continue;
    }
    const [letters, phrase] = parts;
    if (!LETTERS.test(letters)) {
        errors.push(`line ${line}: letters must be lowercase a-z without separators: ${JSON.stringify(letters)}`);
    }
    if (!CJK.test(phrase)) {
        errors.push(`line ${line}: phrase must be CJK only: ${JSON.stringify(phrase)}`);
    }
    if (previous !== "" && letters <= previous) {
        errors.push(`line ${line}: ${letters} does not follow ${previous} (sorted + unique required)`);
    }
    previous = letters;
    if (verbose) console.log(`${letters}\t${phrase}`);
}

if (rows < MIN_ROWS) {
    errors.push(`expected at least ${MIN_ROWS} rows, found ${rows}`);
}

console.log(`common-phrases: ${rows} rows, ${new Set(text.split(/\r?\n/).filter((l) => l.trim() !== "")).size} unique lines`);
if (errors.length > 0) {
    for (const error of errors.slice(0, 40)) console.error(`  FAIL ${error}`);
    if (errors.length > 40) console.error(`  ... ${errors.length - 40} more`);
    console.log("RESULT: FAIL");
    process.exit(1);
}
console.log("RESULT: PASS");
