#!/usr/bin/env node
/*
 * Pack `t9-all.txt` into one `.t9a` container per two-digit bucket and emit
 * `t9-all.idx` v2. The Kotlin reader (`NineKeyAllBinary`) treats every index
 * range as a standalone v2 container, so this script simply concatenates the
 * per-bucket containers and records their byte ranges.
 *
 * Usage:
 *   node tools/gen_t9_all_shards.mjs \
 *     --in app/src/main/assets/usr/share/fcitx5/pinyin/t9-all.txt \
 *     --container app/src/main/assets/usr/share/fcitx5/pinyin/t9-all.t9a \
 *     --idx app/src/main/assets/usr/share/fcitx5/pinyin/t9-all.idx
 *   node tools/gen_t9_all_shards.mjs --check
 */
import { readFileSync, writeFileSync, mkdtempSync, rmSync } from "node:fs";
import { createHash } from "node:crypto";
import { tmpdir } from "node:os";
import { basename, join, dirname, resolve } from "node:path";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));
const PACKER = join(HERE, "pack_t9_all.mjs");
const DEFAULT_IN = "app/src/main/assets/usr/share/fcitx5/pinyin/t9-all.txt";
const DEFAULT_CONTAINER = "app/src/main/assets/usr/share/fcitx5/pinyin/t9-all.t9a";
const DEFAULT_IDX = "app/src/main/assets/usr/share/fcitx5/pinyin/t9-all.idx";
const HEADER = "#t9-all-idx v2";

function parseArgs(argv) {
  const options = {
    in: DEFAULT_IN,
    container: DEFAULT_CONTAINER,
    idx: DEFAULT_IDX,
    check: false,
    print: false,
    packer: PACKER,
    sourceLabel: null,
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--check") options.check = true;
    else if (arg === "--print") options.print = true;
    else if (arg === "--in") options.in = argv[++i];
    else if (arg === "--container") options.container = argv[++i];
    else if (arg === "--idx") options.idx = argv[++i];
    else if (arg === "--packer") options.packer = argv[++i];
    else if (arg === "--source-label") options.sourceLabel = argv[++i];
    else throw new Error(`unknown argument ${arg}`);
  }
  return options;
}

function sha256(bytes) {
  return createHash("sha256").update(bytes).digest("hex");
}

function groupBuckets(text) {
  const buckets = new Map();
  let kept = 0;
  for (const raw of text.split("\n")) {
    const line = raw.trim();
    if (!line || line.startsWith("#")) continue;
    const eq = line.indexOf("=");
    if (eq <= 0) continue;
    const key = line.slice(0, eq);
    if (key.length < 2 || !/^[2-9]+$/.test(key)) continue;
    const prefix = key.slice(0, 2);
    if (!buckets.has(prefix)) buckets.set(prefix, []);
    buckets.get(prefix).push(line);
    kept++;
  }
  return { buckets: new Map([...buckets.entries()].sort()), kept };
}

function packBuckets(options) {
  const input = readFileSync(options.in);
  const text = input.toString("utf8");
  const sourceLabel = options.sourceLabel ?? basename(options.in);
  if (/[\\/]/.test(sourceLabel)) {
    throw new Error(`--source-label must be a basename, got ${JSON.stringify(sourceLabel)}`);
  }
  const { buckets, kept } = groupBuckets(text);
  const work = mkdtempSync(join(tmpdir(), "t9-shards-"));
  const chunks = [];
  const records = [];
  let offset = 0;
  try {
    for (const [prefix, lines] of buckets) {
      const txt = join(work, `${prefix}.txt`);
      const out = join(work, `${prefix}.t9a`);
      writeFileSync(txt, lines.join("\n") + "\n");
      const result = spawnSync(
        process.execPath,
        [resolve(options.packer), "--in", txt, "--out", out],
        { encoding: "utf8" },
      );
      if (result.status !== 0) {
        throw new Error(`packer failed for ${prefix}: ${result.stderr || result.stdout}`);
      }
      const bytes = readFileSync(out);
      if (bytes.length < 32 || bytes.subarray(0, 4).toString() !== "T9A1") {
        throw new Error(`packer produced no container for ${prefix}`);
      }
      chunks.push(bytes);
      records.push({ prefix, offset, length: bytes.length, lines: lines.length });
      offset += bytes.length;
    }
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
  const container = Buffer.concat(chunks);
  const idxLines = [
    HEADER,
    "file=t9-all.t9a",
    `bytes=${container.length}`,
    `sha256=${sha256(container)}`,
    `source=${sourceLabel}`,
    `sourceSha256=${sha256(input)}`,
    ...records.map(
      (r) => `bucket=${r.prefix} offset=${r.offset} length=${r.length} lines=${r.lines}`,
    ),
  ];
  return {
    container,
    idx: Buffer.from(idxLines.join("\n") + "\n", "utf8"),
    records,
    kept,
    sourceLabel,
    sourceSha256: sha256(input),
  };
}

function main() {
  const options = parseArgs(process.argv.slice(2));
  const packed = packBuckets(options);
  const summary = {
    buckets: packed.records.length,
    keys: packed.kept,
    containerBytes: packed.container.length,
    idxBytes: packed.idx.length,
    sha256: sha256(packed.container),
    source: packed.sourceLabel,
    sourceSha256: packed.sourceSha256,
  };
  if (options.print) console.log(JSON.stringify(summary, null, 2));
  if (options.check) {
    const container = readFileSync(options.container);
    const idx = readFileSync(options.idx);
    const ok = container.equals(packed.container) && idx.equals(packed.idx);
    console.log(
      `${ok ? "OK" : "MISMATCH"}: ${packed.records.length} buckets, ` +
        `${packed.container.length} bytes, sha256=${summary.sha256}`,
    );
    process.exit(ok ? 0 : 1);
  }
  writeFileSync(options.container, packed.container);
  writeFileSync(options.idx, packed.idx);
  console.log(
    `t9-all shards -> ${options.container}: ${packed.records.length} buckets, ` +
      `${packed.container.length} bytes (${packed.kept} keys), sha256=${summary.sha256}`,
  );
}

try {
  main();
} catch (error) {
  console.error(`gen_t9_all_shards: ${error.message}`);
  process.exit(1);
}
