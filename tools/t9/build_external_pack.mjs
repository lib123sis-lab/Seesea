#!/usr/bin/env node
/*
 * A2: wrap the shipped nine-key table into an installable external pack.
 *
 * The Android runtime already understands `ninekey-pack/v1` archives
 * (`data/lexicon/ninekey/NineKeyPackInstaller.kt`): a zip that contains exactly
 *
 *   manifest.json
 *   t9-all.t9a
 *   t9-all.idx
 *
 * and whose manifest carries the digests and byte count the installer checks
 * before it swaps the pack into `<external files>/data/ninekey/<id>/`.  A valid
 * pack is layered on top of the builtin assets by `NineKeyAll.layers` (the
 * external table keeps half of the shard cache; see UNION_SHARE), so installing
 * one never touches the APK and uninstalling simply falls back to the bundled
 * table.
 *
 * Usage:
 *   node tools/t9/build_external_pack.mjs                       # write work/t9-external-pack/
 *   node tools/t9/build_external_pack.mjs --check               # verify the pack on disk
 *   node tools/t9/build_external_pack.mjs --id my-pack --out /tmp
 *
 * Exit codes: 0 = ok, 1 = --check mismatch, 2 = usage / unreadable input.
 */
import { createHash } from "node:crypto";
import { existsSync, readFileSync, mkdirSync, writeFileSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { deflateRawSync } from "node:zlib";

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = resolve(HERE, "..", "..");
const PINYIN = join(ROOT, "app", "src", "main", "assets", "usr", "share", "fcitx5", "pinyin");
const DEFAULT_T9A = join(PINYIN, "t9-all.t9a");
const DEFAULT_IDX = join(PINYIN, "t9-all.idx");
const DEFAULT_CURATED = join(ROOT, "tools", "t9_curated.tsv");
const DEFAULT_OUT_DIR = join(ROOT, "work", "t9-external-pack");

const FORMAT = "ninekey-pack/v1";
const FORMAT_VERSION = 1;
const CAPACITY_PER_KEY = 40;
const WORD_MAX_LEN = 10;
const ID_PATTERN = /^[a-z0-9][a-z0-9._-]{0,63}$/;
const ENTRIES = ["manifest.json", "t9-all.t9a", "t9-all.idx"];

function parseArgs(argv) {
  const options = {
    t9a: DEFAULT_T9A,
    idx: DEFAULT_IDX,
    curated: DEFAULT_CURATED,
    id: "penguin-t9-expanded",
    name: "企鹅九键扩展词库",
    outDir: DEFAULT_OUT_DIR,
    check: false,
    json: false,
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--t9a") options.t9a = argv[++i];
    else if (arg === "--idx") options.idx = argv[++i];
    else if (arg === "--curated") options.curated = argv[++i];
    else if (arg === "--id") options.id = argv[++i];
    else if (arg === "--name") options.name = argv[++i];
    else if (arg === "--out") options.outDir = argv[++i];
    else if (arg === "--check") options.check = true;
    else if (arg === "--json") options.json = true;
    else if (arg === "--help" || arg === "-h") {
      console.log("usage: node tools/t9/build_external_pack.mjs [--t9a file] [--idx file] [--curated file] [--id id] [--name name] [--out dir] [--check] [--json]");
      process.exit(0);
    } else throw new Error(`unknown argument ${arg}`);
  }
  if (!ID_PATTERN.test(options.id)) throw new Error(`--id must match ${ID_PATTERN}, got ${JSON.stringify(options.id)}`);
  if (!options.name.trim() || options.name.length > 64) throw new Error("--name must be 1..64 characters");
  return options;
}

function sha256(buffer) {
  return createHash("sha256").update(buffer).digest("hex");
}

function curatedCount(path) {
  if (!existsSync(path)) return 0;
  const words = new Set();
  for (const raw of readFileSync(path, "utf8").split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith("#")) continue;
    const word = line.split("\t")[0].trim();
    if (word) words.add(word);
  }
  return words.size;
}

/** Parse the idx v2 header lines we rely on; throws when the table is unusable. */
function readIdx(text) {
  const header = { buckets: 0, container: null, bytes: null, sha256: null };
  for (const raw of text.split("\n")) {
    const line = raw.trim();
    if (!line) continue;
    if (line.startsWith("#")) continue;
    if (line.startsWith("bucket=")) {
      header.buckets++;
      continue;
    }
    const eq = line.indexOf("=");
    if (eq <= 0) continue;
    const key = line.slice(0, eq);
    const value = line.slice(eq + 1);
    if (key === "file") header.container = value;
    else if (key === "bytes") header.bytes = Number(value);
    else if (key === "sha256") header.sha256 = value;
  }
  return header;
}

// -- deterministic zip -------------------------------------------------------

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let i = 0; i < 256; i++) {
    let c = i;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    table[i] = c >>> 0;
  }
  return table;
})();

function crc32(buffer) {
  let crc = 0xffffffff;
  for (const byte of buffer) crc = CRC_TABLE[(crc ^ byte) & 0xff] ^ (crc >>> 8);
  return (crc ^ 0xffffffff) >>> 0;
}

const DOS_TIME = 0;
const DOS_DATE = (0 << 9) | (1 << 5) | 1; // 1980-01-01

function zip(entries) {
  const locals = [];
  const centrals = [];
  let offset = 0;
  for (const [name, data] of entries) {
    const nameBytes = Buffer.from(name, "utf8");
    const compressed = deflateRawSync(data, { level: 9 });
    const crc = crc32(data);

    const local = Buffer.alloc(30 + nameBytes.length);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0x0800, 6);
    local.writeUInt16LE(8, 8);
    local.writeUInt16LE(DOS_TIME, 10);
    local.writeUInt16LE(DOS_DATE, 12);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(compressed.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBytes.length, 26);
    local.writeUInt16LE(0, 28);
    nameBytes.copy(local, 30);
    locals.push(local, compressed);

    const central = Buffer.alloc(46 + nameBytes.length);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0x0800, 8);
    central.writeUInt16LE(8, 10);
    central.writeUInt16LE(DOS_TIME, 12);
    central.writeUInt16LE(DOS_DATE, 14);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(compressed.length, 20);
    central.writeUInt32LE(data.length, 24);
    central.writeUInt16LE(nameBytes.length, 28);
    central.writeUInt16LE(0, 30);
    central.writeUInt16LE(0, 32);
    central.writeUInt16LE(0, 34);
    central.writeUInt16LE(0, 36);
    central.writeUInt32LE(0, 38);
    central.writeUInt32LE(offset, 42);
    nameBytes.copy(central, 46);
    centrals.push(central);

    offset += local.length + compressed.length;
  }
  const centralBytes = Buffer.concat(centrals);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0);
  end.writeUInt16LE(0, 4);
  end.writeUInt16LE(0, 6);
  end.writeUInt16LE(entries.length, 8);
  end.writeUInt16LE(entries.length, 10);
  end.writeUInt32LE(centralBytes.length, 12);
  end.writeUInt32LE(offset, 16);
  end.writeUInt16LE(0, 20);
  return Buffer.concat([...locals, centralBytes, end]);
}

// -- pack --------------------------------------------------------------------

function build(options) {
  if (!existsSync(options.t9a)) throw new Error(`missing ${options.t9a}`);
  if (!existsSync(options.idx)) throw new Error(`missing ${options.idx}`);

  const t9a = readFileSync(options.t9a);
  const idxBytes = readFileSync(options.idx);
  const idxText = idxBytes.toString("utf8");
  const header = readIdx(idxText);

  if (header.container !== "t9-all.t9a") {
    throw new Error(`idx container must be t9-all.t9a, got ${header.container}`);
  }
  if (header.bytes !== t9a.length) {
    throw new Error(`idx bytes ${header.bytes} does not match t9a ${t9a.length}`);
  }
  const t9aSha = sha256(t9a);
  if (header.sha256 && header.sha256 !== t9aSha) {
    throw new Error("idx sha256 does not match the container; rebuild the table first");
  }

  const manifest = {
    format: FORMAT,
    formatVersion: FORMAT_VERSION,
    id: options.id,
    name: options.name,
    capacityPerKey: CAPACITY_PER_KEY,
    wordMaxLen: WORD_MAX_LEN,
    curatedCount: curatedCount(options.curated) || 1,
    t9aSha256: t9aSha,
    idxSha256: sha256(idxBytes),
    bytes: t9a.length + idxBytes.length,
  };

  const manifestBytes = Buffer.from(JSON.stringify(manifest, null, 2) + "\n", "utf8");
  const archive = zip([
    ["manifest.json", manifestBytes],
    ["t9-all.t9a", t9a],
    ["t9-all.idx", idxBytes],
  ]);

  return {
    archive,
    manifest,
    manifestBytes,
    t9aBytes: t9a.length,
    idxBytes: idxBytes.length,
    buckets: header.buckets,
    path: join(options.outDir, `${options.id}.zip`),
  };
}

function main() {
  const options = parseArgs(process.argv.slice(2));
  const result = build(options);

  if (options.check) {
    if (!existsSync(result.path)) {
      console.error(`pack is missing: ${result.path}`);
      process.exit(1);
    }
    const current = readFileSync(result.path);
    if (!current.equals(result.archive)) {
      console.error(`pack is stale: rebuild with node tools/t9/build_external_pack.mjs`);
      process.exit(1);
    }
    console.log(`pack is up to date: ${result.path} (${current.length} bytes, ${result.manifest.id})`);
    return;
  }

  mkdirSync(options.outDir, { recursive: true });
  writeFileSync(result.path, result.archive);
  const report = {
    path: result.path,
    bytes: result.archive.length,
    t9aBytes: result.t9aBytes,
    idxBytes: result.idxBytes,
    buckets: result.buckets,
    manifest: result.manifest,
  };
  if (options.json) console.log(JSON.stringify(report, null, 2));
  else {
    console.log(
      `external pack -> ${result.path}: ${result.archive.length} bytes ` +
        `(t9a ${result.t9aBytes}, idx ${result.idxBytes}, ${result.buckets} buckets, id ${result.manifest.id})`,
    );
    console.log(`  manifest bytes = ${result.manifest.bytes}, t9aSha256 = ${result.manifest.t9aSha256.slice(0, 12)}…`);
    console.log("  install: settings > 九键词库包 > 导入 zip (or push to <external files>/data/ninekey/)");
  }
}

try {
  main();
} catch (error) {
  console.error(`build_external_pack: ${error.message}`);
  process.exit(2);
}
