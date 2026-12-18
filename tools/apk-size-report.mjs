#!/usr/bin/env node
// APK size report: walks the APK central directory (no unzip / no deps) and
// prints a Markdown breakdown by top-level directory, largest files, and a
// 140 MB budget warning.
//
// Usage:
//   node tools/apk-size-report.mjs [path/to/app.apk] [--top 15] [--json]
//                                  [--out report.md] [--threshold-mb 140]
//
// Exit codes: 0 under budget, 1 over budget, 2 usage / bad APK.

import { readFileSync, readdirSync, writeFileSync, statSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const REPO_ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const DEFAULT_APK = join(REPO_ROOT, "app/build/outputs/apk/debug/org.fcitx.fcitx5.android-0.67-debug.apk");

function die(code, message) {
  console.error(`error: ${message}`);
  process.exit(code);
}

function parseArgs(argv) {
  const out = { apk: null, top: 15, json: false, out: null, thresholdMb: 140 };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    const next = () => {
      const value = argv[++i];
      if (value === undefined) die(2, `missing value for ${arg}`);
      return value;
    };
    if (arg === "--top") out.top = Number(next());
    else if (arg === "--json") out.json = true;
    else if (arg === "--out") out.out = next();
    else if (arg === "--threshold-mb") out.thresholdMb = Number(next());
    else if (arg === "-h" || arg === "--help") {
      console.log("usage: node tools/apk-size-report.mjs [apk] [--top N] [--json] [--out file.md] [--threshold-mb 140]");
      process.exit(0);
    } else if (arg.startsWith("-")) die(2, `unknown argument: ${arg}`);
    else out.apk = arg;
  }
  return out;
}

function pickDefaultApk() {
  const dir = join(REPO_ROOT, "app/build/outputs/apk");
  try {
    const variants = readdirSync(dir, { withFileTypes: true }).filter((e) => e.isDirectory()).map((e) => e.name);
    for (const variant of variants) {
      const sub = join(dir, variant);
      const apks = readdirSync(sub).filter((name) => name.endsWith(".apk"));
      if (apks.length) return join(sub, apks.sort().at(-1));
    }
  } catch { /* fall through to the documented default */ }
  return DEFAULT_APK;
}

// Minimal ZIP central-directory reader: sizes and names only, no decompression.
function readZipEntries(buffer) {
  const EOCD = 0x06054b50;
  const CENTRAL = 0x02014b50;
  let eocd = -1;
  const start = Math.max(0, buffer.length - 0xffff - 22);
  for (let i = buffer.length - 22; i >= start; i--) {
    if (buffer.readUInt32LE(i) === EOCD) { eocd = i; break; }
  }
  if (eocd < 0) die(2, "not a ZIP/APK file (EOCD not found)");
  const total = buffer.readUInt16LE(eocd + 10);
  let offset = buffer.readUInt32LE(eocd + 16);
  const entries = [];
  for (let index = 0; index < total; index++) {
    if (offset + 46 > buffer.length || buffer.readUInt32LE(offset) !== CENTRAL) {
      die(2, `corrupt central directory at entry ${index}`);
    }
    const method = buffer.readUInt16LE(offset + 10);
    const compressed = buffer.readUInt32LE(offset + 20);
    const uncompressed = buffer.readUInt32LE(offset + 24);
    const nameLength = buffer.readUInt16LE(offset + 28);
    const extraLength = buffer.readUInt16LE(offset + 30);
    const commentLength = buffer.readUInt16LE(offset + 32);
    const name = buffer.toString("utf8", offset + 46, offset + 46 + nameLength);
    entries.push({ name, method, compressed, uncompressed });
    offset += 46 + nameLength + extraLength + commentLength;
  }
  return entries;
}

function topGroup(name) {
  if (name.startsWith("assets/")) {
    const parts = name.split("/");
    return parts.length >= 3 ? `assets/${parts[1]}` : "assets";
  }
  if (name.startsWith("lib/")) return "lib";
  if (name.startsWith("res/")) return "res";
  if (name.startsWith("META-INF/")) return "META-INF";
  if (/^classes\d*\.dex$/.test(name)) return "dex";
  return name.split("/")[0];
}

function human(bytes) {
  const units = ["B", "KiB", "MiB", "GiB"];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) { value /= 1024; unit++; }
  return `${value.toFixed(value >= 100 ? 0 : value >= 10 ? 1 : 2)} ${units[unit]}`;
}

function main() {
  const opts = parseArgs(process.argv.slice(2));
  const apk = resolve(opts.apk || pickDefaultApk());
  let size;
  try { size = statSync(apk).size; } catch { die(2, `APK not found: ${apk} (build it or pass a path)`); }
  const entries = readZipEntries(readFileSync(apk));

  const groups = new Map();
  const files = [];
  let uncompressedTotal = 0;
  for (const entry of entries) {
    if (entry.name.endsWith("/")) continue;
    const group = topGroup(entry.name);
    const bucket = groups.get(group) || { count: 0, compressed: 0, uncompressed: 0 };
    bucket.count++;
    bucket.compressed += entry.compressed;
    bucket.uncompressed += entry.uncompressed;
    groups.set(group, bucket);
    uncompressedTotal += entry.uncompressed;
    files.push(entry);
  }
  const sortedGroups = [...groups.entries()].sort((a, b) => b[1].uncompressed - a[1].uncompressed);
  const largest = files.sort((a, b) => b.uncompressed - a.uncompressed).slice(0, opts.top);
  const threshold = Math.round(opts.thresholdMb * 1_000_000);
  const over = size > threshold;
  const report = { apk, size, threshold, over, uncompressedTotal, groups: sortedGroups, largest };

  const lines = [];
  lines.push("# APK size report");
  lines.push("");
  lines.push(`- APK: \`${basename(apk)}\``);
  lines.push(`- Size on disk: **${size.toLocaleString("en-US")} B (${human(size)})**`);
  lines.push(`- Budget: ${opts.thresholdMb} MB (${threshold.toLocaleString("en-US")} B, decimal)`);
  lines.push(`- Uncompressed payload: ${uncompressedTotal.toLocaleString("en-US")} B (${human(uncompressedTotal)})`);
  lines.push(`- Status: ${over ? `⚠️ over budget by ${human(size - threshold)}` : "✅ within budget"}`);
  lines.push("");
  lines.push("| group | files | uncompressed | compressed |");
  lines.push("|---|---:|---:|---:|");
  for (const [group, bucket] of sortedGroups) {
    lines.push(`| ${group} | ${bucket.count} | ${human(bucket.uncompressed)} | ${human(bucket.compressed)} |`);
  }
  lines.push("");
  lines.push(`## Largest ${largest.length} files`);
  lines.push("");
  lines.push("| file | uncompressed | method |");
  lines.push("|---|---:|---:|");
  for (const file of largest) lines.push(`| ${file.name} | ${human(file.uncompressed)} | ${file.method === 8 ? "deflate" : file.method === 0 ? "stored" : file.method} |`);

  const markdown = lines.join("\n") + "\n";
  if (opts.out) {
    writeFileSync(resolve(opts.out), markdown);
    console.error(`wrote ${opts.out}`);
  }
  if (opts.json) console.log(JSON.stringify(report, null, 2));
  else process.stdout.write(markdown);
  process.exit(over ? 1 : 0);
}

main();
