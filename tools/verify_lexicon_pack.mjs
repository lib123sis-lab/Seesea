#!/usr/bin/env node
// Validate a penguin-lexicon-v1.zip: schema, manifest consistency, row parsing,
// duplicates, and optional sample hits against a t9 index table.
import { readFileSync, existsSync } from "node:fs";
import { createHash } from "node:crypto";
import { pathToFileURL } from "node:url";
import { readZip } from "./lexicon_pack_zip.mjs";
import { SCHEMA, parseWords } from "./gen_lexicon_pack.mjs";

function argOf(argv, name, fallback) {
  const i = argv.indexOf(`--${name}`);
  return i >= 0 && i + 1 < argv.length ? argv[i + 1] : fallback;
}

export function verifyPack(buf, { indexText = null, samples = 20 } = {}) {
  const errors = [];
  const notes = [];
  const files = readZip(buf);
  const names = [...files.keys()].sort();
  if (names.join(",") !== "manifest.json,words.tsv") errors.push(`unexpected entries: ${names.join(", ") || "(none)"}`);
  if (!files.has("manifest.json") || !files.has("words.tsv")) return { errors, manifest: null, rows: [] };

  let manifest;
  try {
    manifest = JSON.parse(files.get("manifest.json").toString("utf8"));
  } catch (e) {
    errors.push(`manifest.json is not valid JSON: ${e.message}`);
    return { errors, manifest: null, rows: [] };
  }
  for (const key of ["schema", "version", "createdAt", "wordCount", "minAppVersion", "notes"]) {
    if (!(key in manifest)) errors.push(`manifest missing '${key}'`);
  }
  if (manifest.schema !== SCHEMA) errors.push(`unsupported schema '${manifest.schema}' (want '${SCHEMA}')`);
  for (const key of ["version", "wordCount", "minAppVersion"]) {
    if (!Number.isInteger(manifest[key]) || manifest[key] < 0) errors.push(`manifest.${key} must be a non-negative integer`);
  }
  if (typeof manifest.createdAt !== "string" || Number.isNaN(Date.parse(manifest.createdAt))) errors.push(`manifest.createdAt is not an ISO timestamp`);
  if (typeof manifest.notes !== "string") errors.push(`manifest.notes must be a string`);

  const wordsText = files.get("words.tsv").toString("utf8");
  if (wordsText.includes("\uFFFD")) errors.push("words.tsv is not valid UTF-8");
  if (wordsText.charCodeAt(0) === 0xfeff) errors.push("words.tsv must not contain a BOM");
  const { rows, errors: parseErrors } = parseWords(wordsText);
  errors.push(...parseErrors.slice(0, 20));
  if (parseErrors.length > 20) errors.push(`... and ${parseErrors.length - 20} more row errors`);
  if (rows.length !== manifest.wordCount) errors.push(`wordCount mismatch: manifest ${manifest.wordCount}, parsed ${rows.length}`);
  notes.push(`${rows.length} rows, ${buf.length} bytes, sha256 ${createHash("sha256").update(buf).digest("hex")}`);

  if (indexText) {
    // The reference may be t9-index (top-N per key) or t9-full (word|pinyin pairs); both are
    // scanned for CJK word tokens. Index misses are warnings because it only keeps 32 words/key.
    const seen = new Set(indexText.match(/[\u4e00-\u9fff]{2,}/g) || []);
    const step = Math.max(1, Math.floor(rows.length / Math.max(1, samples)));
    let hits = 0;
    let checked = 0;
    const misses = [];
    for (let i = 0; i < rows.length && checked < samples; i += step, checked++) {
      if (seen.has(rows[i].word)) hits++;
      else misses.push(rows[i].word);
    }
    notes.push(`sampled ${checked}/${rows.length} rows, ${hits} hit reference`);
    if (checked > 0 && hits === 0) errors.push("sample check found no hits (wrong reference table?)");
    else if (misses.length) notes.push(`reference misses (warning): ${misses.slice(0, 5).join(", ")}`);
  }
  return { errors, manifest, rows, notes };
}

function main() {
  const argv = process.argv.slice(2);
  const packPath = argv[0] && !argv[0].startsWith("--") ? argv[0] : argOf(argv, "pack");
  if (!packPath || !existsSync(packPath)) {
    console.error("usage: verify_lexicon_pack.mjs <pack.zip> [--index <t9-index.txt>] [--samples N]");
    process.exit(2);
  }
  const indexPath = argOf(argv, "index", null);
  const samples = Number(argOf(argv, "samples", "20"));
  const indexText = indexPath ? readFileSync(indexPath, "utf8") : null;
  const { errors, manifest, notes } = verifyPack(readFileSync(packPath), { indexText, samples });
  if (errors.length) {
    console.error(`FAIL ${packPath}`);
    for (const e of errors) console.error(`  - ${e}`);
    process.exit(1);
  }
  console.log(`PASS ${packPath}`);
  console.log(`  schema=${manifest.schema} version=${manifest.version} wordCount=${manifest.wordCount} minAppVersion=${manifest.minAppVersion}`);
  for (const n of notes) console.log(`  ${n}`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) main();
