#!/usr/bin/env node
/**
 * Generate / verify the shard index for the whole-dictionary nine-key fallback table.
 *
 * `t9-all.txt` is ~8 MiB and is currently parsed in full when the third lexicon shard
 * loads. `NineKeyAll` can instead read only the buckets it needs: this script records the
 * byte range and line count of every two-digit bucket (the first two digits of a key) in
 * `t9-all.idx`, which the Kotlin loader then uses for range reads and an LRU cache.
 *
 * Usage:
 *   node tools/gen_t9_all_index.mjs            # write t9-all.idx
 *   node tools/gen_t9_all_index.mjs --check    # exit 1 if the file on disk is stale
 *   node tools/gen_t9_all_index.mjs --print    # print the index, do not write
 *
 * Index format (UTF-8, one record per line):
 *   #t9-all-idx v1
 *   file=t9-all.txt
 *   bytes=<size of t9-all.txt>
 *   sha256=<sha256 of t9-all.txt>
 *   bucket=<two digits> offset=<byte offset> length=<byte length> lines=<line count>
 */
import { createHash } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const ASSETS = join(ROOT, "app", "src", "main", "assets");
const SOURCE = join(ASSETS, "usr", "share", "fcitx5", "pinyin", "t9-all.txt");
const TARGET = join(ASSETS, "usr", "share", "fcitx5", "pinyin", "t9-all.idx");

const DIGITS_RE = /^[2-9]{2,}$/;

function fail(message) {
  console.error(`error: ${message}`);
  process.exit(2);
}

function sha256(bytes) {
  return createHash("sha256").update(bytes).digest("hex");
}

function buildIndex(buffer) {
  const text = buffer.toString("utf8");
  // t9-all.txt is LF-only; splitting on "\n" keeps byte offsets exact (every line is +1).
  const lines = text.split("\n");
  const buckets = [];
  let offset = 0;
  let current = null;
  for (const line of lines) {
    const bytes = Buffer.byteLength(line, "utf8") + (line === lines[lines.length - 1] ? 0 : 1);
    const trimmed = line.trim();
    if (trimmed !== "" && !trimmed.startsWith("#")) {
      const eq = trimmed.indexOf("=");
      if (eq > 0) {
        const key = trimmed.slice(0, eq);
        if (!DIGITS_RE.test(key)) fail(`invalid key ${JSON.stringify(key)} at ${trimmed.slice(0, 40)}`);
        const bucket = key.slice(0, 2);
        if (current === null || current.bucket !== bucket) {
          current = { bucket, offset, length: 0, lines: 0 };
          buckets.push(current);
        }
        current.length += bytes;
        current.lines += 1;
      }
    }
    offset += bytes;
  }
  return { size: buffer.length, hash: sha256(buffer), buckets };
}

function render(buffer) {
  const index = buildIndex(buffer);
  const out = [
    "#t9-all-idx v1",
    "file=t9-all.txt",
    `bytes=${index.size}`,
    `sha256=${index.hash}`,
  ];
  for (const bucket of index.buckets) {
    out.push(
      `bucket=${bucket.bucket} offset=${bucket.offset} length=${bucket.length} lines=${bucket.lines}`,
    );
  }
  return { text: out.join("\n") + "\n", buckets: index.buckets.length };
}

const source = readFileSync(SOURCE);
const rendered = render(source);
const mode = process.argv.includes("--check") ? "check" : process.argv.includes("--print") ? "print" : "write";

if (mode === "print") {
  process.stdout.write(rendered.text);
} else if (mode === "check") {
  let existing;
  try {
    existing = readFileSync(TARGET, "utf8");
  } catch {
    fail("t9-all.idx is missing; run node tools/gen_t9_all_index.mjs");
  }
  if (existing !== rendered.text) {
    fail("t9-all.idx is stale; run node tools/gen_t9_all_index.mjs");
  }
  console.log(`OK: ${rendered.buckets} buckets, sha256 ${sha256(source).slice(0, 12)}…`);
} else {
  writeFileSync(TARGET, rendered.text, "utf8");
  console.log(`wrote ${TARGET} (${rendered.buckets} buckets)`);
}
