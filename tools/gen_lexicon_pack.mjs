#!/usr/bin/env node
// Generate penguin-lexicon-v1.zip from words.tsv (word<TAB>pinyin<TAB>frequency).
// Deterministic: same input + createdAt produces byte-identical archives.
import { readFileSync, writeFileSync, existsSync } from "node:fs";
import { createHash } from "node:crypto";
import { basename } from "node:path";
import { pathToFileURL } from "node:url";
import { writeZip, readZip } from "./lexicon_pack_zip.mjs";

export const SCHEMA = "penguin-lexicon/1";
export const DEFAULT_CREATED_AT = "2026-11-25T00:00:00Z";
const PINYIN = /^[a-z]+(?:'[a-z]+)*$/;

export function parseWords(text, source = "words.tsv") {
  const errors = [];
  const seen = new Set();
  const rows = [];
  const lines = text.split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (line.trim() === "" || line.startsWith("#")) continue;
    const cols = line.split("\t");
    if (cols.length !== 3) { errors.push(`${source}:${i + 1}: expected 3 columns, got ${cols.length}`); continue; }
    const [word, pinyin, freqRaw] = cols;
    if (word.length === 0) { errors.push(`${source}:${i + 1}: empty word`); continue; }
    if (/[\s\u0000-\u001f]/.test(word)) { errors.push(`${source}:${i + 1}: whitespace/control in word`); continue; }
    if (!PINYIN.test(pinyin)) { errors.push(`${source}:${i + 1}: bad pinyin '${pinyin}'`); continue; }
    const freq = Number(freqRaw);
    if (!Number.isInteger(freq) || freq <= 0 || freq > 2147483647) { errors.push(`${source}:${i + 1}: bad frequency '${freqRaw}'`); continue; }
    if (seen.has(word)) { errors.push(`${source}:${i + 1}: duplicate word '${word}'`); continue; }
    seen.add(word);
    rows.push({ word, pinyin, freq });
  }
  return { rows, errors };
}

export function buildPack({ wordsText, version, createdAt, minAppVersion, notes }) {
  const { rows, errors } = parseWords(wordsText);
  if (errors.length) throw new Error(errors.slice(0, 10).join("\n"));
  if (rows.length === 0) throw new Error("words.tsv has no entries");
  const manifest = {
    schema: SCHEMA,
    version,
    createdAt,
    wordCount: rows.length,
    minAppVersion,
    notes,
  };
  const wordsOut = rows.map((r) => `${r.word}\t${r.pinyin}\t${r.freq}`).join("\n") + "\n";
  const zip = writeZip([
    { name: "manifest.json", data: Buffer.from(JSON.stringify(manifest, null, 2) + "\n", "utf8") },
    { name: "words.tsv", data: Buffer.from(wordsOut, "utf8") },
  ]);
  return { zip, manifest, rows };
}

export function inspectPack(buf) {
  const files = readZip(buf);
  const names = [...files.keys()].sort();
  if (names.join(",") !== "manifest.json,words.tsv") throw new Error(`unexpected zip entries: ${names.join(", ")}`);
  const manifest = JSON.parse(files.get("manifest.json").toString("utf8"));
  return { manifest, wordsText: files.get("words.tsv").toString("utf8") };
}

function argOf(argv, name, fallback) {
  const i = argv.indexOf(`--${name}`);
  return i >= 0 && i + 1 < argv.length ? argv[i + 1] : fallback;
}

function main() {
  const argv = process.argv.slice(2);
  const wordsPath = argOf(argv, "words");
  const out = argOf(argv, "out");
  if (!wordsPath || !out) {
    console.error("usage: gen_lexicon_pack.mjs --words <tsv> --out <zip> [--version N] [--created-at ISO] [--min-app-version N] [--notes TEXT] [--check]");
    process.exit(2);
  }
  const version = Number(argOf(argv, "version", "1"));
  const minAppVersion = Number(argOf(argv, "min-app-version", "0"));
  const notes = String(argOf(argv, "notes", ""));
  const wordsText = readFileSync(wordsPath, "utf8").replace(/^\uFEFF/, "");

  let createdAt = argOf(argv, "created-at", "");
  if (!createdAt && existsSync(out)) {
    try { createdAt = inspectPack(readFileSync(out)).manifest.createdAt || ""; } catch { /* regenerate below */ }
  }
  if (!createdAt) createdAt = process.env.SOURCE_DATE_EPOCH ? new Date(Number(process.env.SOURCE_DATE_EPOCH) * 1000).toISOString().replace(/\.\d{3}Z$/, "Z") : DEFAULT_CREATED_AT;

  const { zip, manifest, rows } = buildPack({ wordsText, version, createdAt, minAppVersion, notes });
  const sha = createHash("sha256").update(zip).digest("hex");
  if (argv.includes("--check")) {
    if (!existsSync(out)) { console.error(`MISMATCH: ${out} missing`); process.exit(1); }
    const existing = readFileSync(out);
    const { manifest: oldManifest } = inspectPack(existing);
    const diff = ["schema", "version", "wordCount", "minAppVersion", "notes"].filter((k) => oldManifest[k] !== manifest[k]);
    if (diff.length) { console.error(`MISMATCH: manifest fields changed: ${diff.join(", ")}`); process.exit(1); }
    if (createHash("sha256").update(existing).digest("hex") !== sha) {
      console.error(`MISMATCH: ${basename(out)} bytes differ (${existing.length} vs ${zip.length})`);
      process.exit(1);
    }
    console.log(`OK ${out} (${rows.length} words, ${zip.length} bytes, sha256 ${sha})`);
    return;
  }
  writeFileSync(out, zip);
  console.log(`wrote ${out} (${rows.length} words, ${zip.length} bytes, sha256 ${sha})`);
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) main();
