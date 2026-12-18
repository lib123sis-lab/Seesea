#!/usr/bin/env node
// APK size ledger: reads one APK (newest under app/build/outputs/apk by default),
// prints the res/assets/lib/dex breakdown plus the ten largest entries, and appends
// one row to docs/development-v058/APK-LEDGER.md with the delta against the previous row.
//
// Reporting only: always exits 0 (the hard APK gate was removed on 2026-11-25).
//
// Usage:
//   node tools/audit/apk-ledger.mjs [path/to.apk] [--note "what changed"] [--ledger file.md]

import { readFileSync, readdirSync, statSync, writeFileSync, existsSync, mkdirSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const REPO_ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const DEFAULT_LEDGER = join(REPO_ROOT, "docs/development-v058/APK-LEDGER.md");

function die(code, message) {
  console.error(`error: ${message}`);
  process.exit(code);
}

function parseArgs(argv) {
  const out = { apk: null, note: "", ledger: DEFAULT_LEDGER, top: 10 };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    const next = () => {
      const value = argv[++i];
      if (value === undefined) die(2, `missing value for ${arg}`);
      return value;
    };
    if (arg === "--note") out.note = next();
    else if (arg === "--ledger") out.ledger = next();
    else if (arg === "--top") out.top = Number(next());
    else if (arg === "-h" || arg === "--help") {
      console.log("usage: node tools/audit/apk-ledger.mjs [apk] [--note text] [--ledger file.md] [--top N]");
      process.exit(0);
    } else if (arg.startsWith("-")) die(2, `unknown argument: ${arg}`);
    else out.apk = arg;
  }
  return out;
}

// Newest APK wins; release is preferred when timestamps are equal-ish (ledger records what we ship).
function pickApk() {
  const root = join(REPO_ROOT, "app/build/outputs/apk");
  const found = [];
  const walk = (dir) => {
    let entries;
    try {
      entries = readdirSync(dir, { withFileTypes: true });
    } catch {
      return;
    }
    for (const entry of entries) {
      const path = join(dir, entry.name);
      if (entry.isDirectory()) walk(path);
      else if (entry.name.endsWith(".apk") && !entry.name.includes("androidTest")) {
        found.push({ path, mtime: statSync(path).mtimeMs });
      }
    }
  };
  walk(root);
  if (!found.length) die(2, "no APK under app/build/outputs/apk — build one first or pass a path");
  found.sort((a, b) => {
    const release = Number(b.path.includes("release")) - Number(a.path.includes("release"));
    return release || b.mtime - a.mtime;
  });
  return found[0].path;
}

// Minimal ZIP central-directory reader (sizes only, no decompression).
function readZipEntries(buffer) {
  const EOCD = 0x06054b50;
  const CENTRAL = 0x02014b50;
  let eocd = -1;
  for (let i = buffer.length - 22; i >= Math.max(0, buffer.length - 0xffff - 22); i--) {
    if (buffer.readUInt32LE(i) === EOCD) {
      eocd = i;
      break;
    }
  }
  if (eocd < 0) die(2, "not a ZIP/APK (EOCD not found)");
  const total = buffer.readUInt16LE(eocd + 10);
  let offset = buffer.readUInt32LE(eocd + 16);
  const entries = [];
  for (let index = 0; index < total; index++) {
    if (offset + 46 > buffer.length || buffer.readUInt32LE(offset) !== CENTRAL) {
      die(2, `corrupt central directory at entry ${index}`);
    }
    const compressed = buffer.readUInt32LE(offset + 20);
    const uncompressed = buffer.readUInt32LE(offset + 24);
    const nameLength = buffer.readUInt16LE(offset + 28);
    const extraLength = buffer.readUInt16LE(offset + 30);
    const commentLength = buffer.readUInt16LE(offset + 32);
    const name = buffer.toString("utf8", offset + 46, offset + 46 + nameLength);
    entries.push({ name, compressed, uncompressed });
    offset += 46 + nameLength + extraLength + commentLength;
  }
  return entries;
}

function bucketOf(name) {
  if (name.startsWith("res/")) return "res";
  if (name.startsWith("assets/")) return "assets";
  if (name.startsWith("lib/")) return "lib";
  if (/^classes\d*\.dex$/.test(name)) return "dex";
  return "other";
}

function mib(bytes) {
  return bytes / 1024 / 1024;
}

function fmtMib(bytes) {
  return mib(bytes).toFixed(2);
}

function localStamp() {
  const parts = new Intl.DateTimeFormat("sv-SE", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).format(new Date());
  return parts.replace(",", "");
}

function readPrevious(doc) {
  if (!existsSync(doc)) return null;
  const lines = readFileSync(doc, "utf8").split(/\r?\n/);
  for (let i = lines.length - 1; i >= 0; i--) {
    const line = lines[i].trim();
    if (!line.startsWith("|")) continue;
    const cells = line.split("|").map((cell) => cell.trim()).filter(Boolean);
    if (cells.length < 6 || /^时间$/.test(cells[0]) || /^-+$/.test(cells[0])) continue;
    const bytes = Number(cells[2].replace(/[^0-9]/g, ""));
    if (!Number.isFinite(bytes) || bytes <= 0) continue;
    return { bytes, line };
  }
  return null;
}

function ensureLedger(doc) {
  if (existsSync(doc)) return;
  mkdirSync(dirname(doc), { recursive: true });
  writeFileSync(
    doc,
    [
      "# APK 体积账本",
      "",
      "> 只记录、不拦截（2026-11-25 起移除硬门禁）。每次 `assembleDebug` / `assembleRelease`",
      "> 后运行 `node tools/audit/apk-ledger.mjs` 追加一行；ΔAPK 相对上一行。",
      "> 四桶口径：`res/`、`assets/`、`lib/`、`classes*.dex`（压缩后字节，other 未计入）。",
      "",
      "| 日期 | 版本 | APK 总量 | res | assets | lib | dex | 本版增量 | 说明 |",
      "| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
      "",
      "## 最近一次明细",
      "",
      "（由脚本重写）",
      "",
    ].join("\n"),
  );
}

function main() {
  const opts = parseArgs(process.argv.slice(2));
  const apk = resolve(opts.apk || pickApk());
  let total;
  try {
    total = statSync(apk).size;
  } catch {
    die(2, `APK not found: ${apk}`);
  }
  const entries = readZipEntries(readFileSync(apk));
  const buckets = { res: 0, assets: 0, lib: 0, dex: 0, other: 0 };
  const files = [];
  for (const entry of entries) {
    if (entry.name.endsWith("/")) continue;
    buckets[bucketOf(entry.name)] += entry.compressed;
    files.push(entry);
  }
  files.sort((a, b) => b.compressed - a.compressed);

  const variant = /release/.test(apk) ? "release" : "debug";
  const doc = resolve(opts.ledger);
  ensureLedger(doc);
  const previous = readPrevious(doc);
  const delta = previous ? total - previous.bytes : 0;
  const stamp = localStamp();
  const note = (opts.note || "").replace(/\|/g, "/").trim();

  const row =
    `| ${stamp} | ${variant} | ${total} | ${fmtMib(buckets.res)} | ${fmtMib(buckets.assets)} | ` +
    `${fmtMib(buckets.lib)} | ${fmtMib(buckets.dex)} | ` +
    `${previous ? (delta >= 0 ? "+" : "") + delta : "—"} | ${note} |`;

  const text = readFileSync(doc, "utf8");
  const lines = text.split(/\r?\n/);
  // Insert after the main ledger table (header starts with "| 日期 |"), not after incidental
  // tables in the rules/detail sections.
  let insertAt = lines.findIndex((line) => line.startsWith("| 日期 |"));
  if (insertAt >= 0) {
    while (insertAt + 1 < lines.length && lines[insertAt + 1].startsWith("|")) insertAt++;
  } else {
    insertAt = lines.length - 1;
    for (let i = 0; i < lines.length; i++) if (lines[i].startsWith("|")) insertAt = i;
  }
  lines.splice(insertAt + 1, 0, row);

  const details = [
    "## 最近一次明细",
    "",
    `\`${basename(apk)}\` — ${total} B (${fmtMib(total)} MiB)，${entries.length} entries，` +
      `变体 ${variant}，时间 ${stamp}。`,
    "",
    `| 分桶 | MiB | 字节 |`,
    `| --- | ---: | ---: |`,
    `| res/ | ${fmtMib(buckets.res)} | ${buckets.res} |`,
    `| assets/ | ${fmtMib(buckets.assets)} | ${buckets.assets} |`,
    `| lib/ | ${fmtMib(buckets.lib)} | ${buckets.lib} |`,
    `| classes*.dex | ${fmtMib(buckets.dex)} | ${buckets.dex} |`,
    `| other | ${fmtMib(buckets.other)} | ${buckets.other} |`,
    "",
    `前 ${opts.top} 大条目（压缩后）：`,
    "",
    `| 条目 | MiB | 字节 |`,
    `| --- | ---: | ---: |`,
    ...files.slice(0, opts.top).map((entry) => `| \`${entry.name}\` | ${fmtMib(entry.compressed)} | ${entry.compressed} |`),
    "",
  ].join("\n");
  const detailsStart = lines.findIndex((line) => line === "## 最近一次明细");
  if (detailsStart >= 0) lines.splice(detailsStart, lines.length - detailsStart, ...details.split("\n"));
  else lines.push(...details.split("\n"));
  writeFileSync(doc, lines.join("\n"));

  console.log(`apk-ledger: ${apk}`);
  console.log(`  ${variant} ${total} B (${fmtMib(total)} MiB)${previous ? `, Δ ${delta >= 0 ? "+" : ""}${delta} B` : ", first row"}`);
  console.log(`  res ${fmtMib(buckets.res)} | assets ${fmtMib(buckets.assets)} | lib ${fmtMib(buckets.lib)} | dex ${fmtMib(buckets.dex)} | other ${fmtMib(buckets.other)} MiB`);
  console.log("  top:");
  for (const entry of files.slice(0, opts.top)) {
    console.log(`    ${fmtMib(entry.compressed).padStart(8)} MiB  ${entry.name}`);
  }
  console.log(`  ledger: ${doc}`);
}

main();
