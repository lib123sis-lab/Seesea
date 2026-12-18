#!/usr/bin/env node
/**
 * Hotword pack builder (task: 10 MB 热词/实体包).
 *
 * Hotword pack format `hotword-pack/v1` is a zip with exactly two entries:
 *
 *   manifest.json
 *   {
 *     "format": "hotword-pack/v1",
 *     "formatVersion": 1,
 *     "id": "penguin-hotword-zh",
 *     "name": "企鹅热词包（中文）",
 *     "version": "1.0.0",
 *     "wordCount": 900,
 *     "files": { "words.tsv": { "sha256": "…", "bytes": 12345 } },
 *     "bytes": 12500
 *   }
 *
 *   words.tsv    word<TAB>pinyin<TAB>weight<TAB>category   (UTF-8 / LF)
 *
 * `bytes` is the sum of the uncompressed payload sizes listed in `files`.
 *
 * Modes
 *   --resolve   merge everything under tools/hotword/seeds/ and write
 *               tools/hotword/seed.tsv for review (pinyin comes from the row itself,
 *               pinyin-overrides.tsv, or the bundled t9-full lexicon)
 *   (default)   build app/src/main/assets/hotword/hotword-pack-v1.zip, merged.tsv
 *               and pack-meta.json from the merged seed rows
 *   --check     rebuild in memory and verify the checked-in assets match
 *
 * Seed lines are `word<TAB>weight<TAB>category` or
 * `word<TAB>pinyin<TAB>weight<TAB>category`; duplicate words keep the more
 * specific category (地名 > 品牌 > App > 人名 > 网络 > 文娱 > 综合), then the
 * higher weight, and all surviving weights are normalized to [0.4, 2.0].
 *
 * Usage
 *   node tools/hotword/mine_seeds.mjs      # refresh seeds/mined-*.tsv from the workspace corpora
 *   node tools/hotword/build_pack.mjs --resolve
 *   node tools/hotword/build_pack.mjs
 *   node tools/hotword/build_pack.mjs --check
 *   node tools/hotword/verify_assets.mjs   # full asset/manifest/meta audit
 *
 * Exit codes: 0 = ok, 1 = validation/build/check failure, 2 = usage error.
 */
import { createHash } from "node:crypto";
import { existsSync, readFileSync, readdirSync, statSync, writeFileSync, mkdirSync } from "node:fs";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { deflateRawSync } from "node:zlib";
import { CATEGORIES, isValidWord, isValidPinyin } from "./row_contract.mjs";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const TOOL_DIR = join(ROOT, "tools/hotword");
const ASSET_DIR = join(ROOT, "app/src/main/assets/hotword");
const LEXICON = join(ROOT, "app/src/main/assets/usr/share/fcitx5/pinyin/t9-full.txt");
const SEED = join(TOOL_DIR, "seed.tsv");
const SEEDS_DIR = join(TOOL_DIR, "seeds");
const OVERRIDES = join(TOOL_DIR, "pinyin-overrides.tsv");

const PACK_ID = "penguin-hotword-zh";
const PACK_NAME = "企鹅热词包（中文）";
const PACK_VERSION = "1.0.0";
const FORMAT = "hotword-pack/v1";
const FORMAT_VERSION = 1;
const MANIFEST_NAME = "manifest.json";
const WORDS_NAME = "words.tsv";
/** Curated categories win over mined ones when the same word appears twice. */
const CATEGORY_PRIORITY = new Map([
    ["地名", 0],
    ["品牌", 1],
    ["App", 2],
    ["人名", 3],
    ["网络", 4],
    ["文娱", 5],
    ["综合", 9],
]);
const MAX_PACK_BYTES = 8 * 1024 * 1024;
const MAX_MERGED_BYTES = 2 * 1024 * 1024;
const MIN_WORDS = 5000;
const MAX_WORDS = 50000;
const MIN_WEIGHT = 0.4;
const MAX_WEIGHT = 2.0;

// ---------------------------------------------------------------------------
// small utilities
// ---------------------------------------------------------------------------

function fail(message) {
    console.error(`build_pack: ${message}`);
    process.exit(1);
}

function sha256(buffer) {
    return createHash("sha256").update(buffer).digest("hex");
}

function normalizePinyin(raw) {
    return raw
        .trim()
        .toLowerCase()
        .replace(/['’\s]/g, "");
}

function normalizeWord(raw) {
    return raw.trim();
}

function formatWeight(weight) {
    return String(Math.round(weight * 100) / 100);
}

/**
 * Walks every `<word>\t<weight>\t<category>` or `<word>\t<pinyin>\t<weight>\t<category>`
 * file under `tools/hotword/seeds/`. A seed row may carry its own pinyin; otherwise the
 * resolver falls back to t9-full, pinyin-overrides.tsv, or the word itself when it is
 * already ASCII.
 */
function readSeedFiles() {
    if (!existsSync(SEEDS_DIR)) fail(`missing seed directory ${relative(ROOT, SEEDS_DIR)}`);
    const names = readdirSync(SEEDS_DIR)
        .filter((name) => name.endsWith(".tsv"))
        .sort();
    const rows = [];
    for (const name of names) {
        const path = join(SEEDS_DIR, name);
        const lines = readFileSync(path, "utf8").split("\n");
        lines.forEach((line, index) => {
            if (!line.trim() || line.startsWith("#")) return;
            const cells = line.split("\t");
            const where = `seeds/${name}:${index + 1}`;
            if (cells.length !== 3 && cells.length !== 4) {
                fail(`${where}: expected 3 or 4 columns, got ${cells.length}`);
            }
            const word = normalizeWord(cells[0]);
            const weight = Number(cells[cells.length - 2]);
            const category = cells[cells.length - 1].trim();
            if (!isValidWord(word)) fail(`${where}: invalid word "${word}"`);
            if (!Number.isFinite(weight) || weight <= 0 || weight > 100) {
                fail(`${where}: bad weight "${cells[cells.length - 2]}"`);
            }
            if (!CATEGORIES.includes(category)) {
                fail(`${where}: unknown category "${category}"`);
            }
            const pinyin = cells.length === 4 ? normalizePinyin(cells[1]) : null;
            if (pinyin !== null && !isValidPinyin(pinyin)) {
                fail(`${where}: bad pinyin "${cells[1]}"`);
            }
            rows.push({ word, pinyin, weight, category, source: name });
        });
    }
    return rows;
}

/** word -> pinyin from the bundled t9-full lexicon (apostrophes stripped). */
function loadLexiconPinyin() {
    const map = new Map();
    const lines = readFileSync(LEXICON, "utf8").split("\n");
    for (const line of lines) {
        if (!line || line.startsWith("#")) continue;
        const eq = line.indexOf("=");
        if (eq <= 0) continue;
        const cells = line.slice(eq + 1).split("|");
        for (let i = 0; i + 1 < cells.length; i += 2) {
            const word = cells[i].trim();
            if (!word || map.has(word)) continue;
            const pinyin = normalizePinyin(cells[i + 1]);
            if (isValidPinyin(pinyin)) map.set(word, pinyin);
        }
    }
    return map;
}

function loadOverrides() {
    const map = new Map();
    if (!existsSync(OVERRIDES)) return map;
    const lines = readFileSync(OVERRIDES, "utf8").split("\n");
    lines.forEach((line, index) => {
        if (!line.trim() || line.startsWith("#")) return;
        const cells = line.split("\t");
        if (cells.length !== 2) fail(`pinyin-overrides.tsv:${index + 1}: expected word<TAB>pinyin`);
        const word = normalizeWord(cells[0]);
        const pinyin = normalizePinyin(cells[1]);
        if (!isValidWord(word) || !isValidPinyin(pinyin)) {
            fail(`pinyin-overrides.tsv:${index + 1}: bad row "${line}"`);
        }
        map.set(word, pinyin);
    });
    return map;
}

// ---------------------------------------------------------------------------
// determinism-friendly zip writer (store or deflate, fixed timestamp)
// ---------------------------------------------------------------------------

const CRC_TABLE = (() => {
    const table = new Uint32Array(256);
    for (let n = 0; n < 256; n++) {
        let c = n;
        for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
        table[n] = c >>> 0;
    }
    return table;
})();

function crc32(buffer) {
    let crc = 0xffffffff;
    for (const byte of buffer) crc = CRC_TABLE[(crc ^ byte) & 0xff] ^ (crc >>> 8);
    return (crc ^ 0xffffffff) >>> 0;
}

/** Fixed 1980-01-01 00:00 DOS timestamp keeps the archive reproducible. */
function dosDateTime() {
    return { time: 0, date: 0x21 };
}

function zipBuffer(entries) {
    const sorted = [...entries].sort((left, right) => (left.name < right.name ? -1 : 1));
    const chunks = [];
    const central = [];
    let offset = 0;
    for (const entry of sorted) {
        const name = Buffer.from(entry.name, "utf8");
        const data = Buffer.isBuffer(entry.data) ? entry.data : Buffer.from(entry.data, "utf8");
        const compressed = deflateRawSync(data, { level: 9 });
        const useDeflate = compressed.length < data.length;
        const payload = useDeflate ? compressed : data;
        const method = useDeflate ? 8 : 0;
        const crc = crc32(data);
        const { time, date } = dosDateTime();

        const local = Buffer.alloc(30);
        local.writeUInt32LE(0x04034b50, 0);
        local.writeUInt16LE(20, 4); // version needed
        local.writeUInt16LE(0x0800, 6); // UTF-8 name flag
        local.writeUInt16LE(method, 8);
        local.writeUInt16LE(time, 10);
        local.writeUInt16LE(date, 12);
        local.writeUInt32LE(crc, 14);
        local.writeUInt32LE(payload.length, 18);
        local.writeUInt32LE(data.length, 22);
        local.writeUInt16LE(name.length, 26);
        local.writeUInt16LE(0, 28);

        chunks.push(local, name, payload);

        const header = Buffer.alloc(46);
        header.writeUInt32LE(0x02014b50, 0);
        header.writeUInt16LE(20, 4); // version made by
        header.writeUInt16LE(20, 6); // version needed
        header.writeUInt16LE(0x0800, 8);
        header.writeUInt16LE(method, 10);
        header.writeUInt16LE(time, 12);
        header.writeUInt16LE(date, 14);
        header.writeUInt32LE(crc, 16);
        header.writeUInt32LE(payload.length, 20);
        header.writeUInt32LE(data.length, 24);
        header.writeUInt16LE(name.length, 28);
        header.writeUInt16LE(0, 30); // extra
        header.writeUInt16LE(0, 32); // comment
        header.writeUInt16LE(0, 34); // disk
        header.writeUInt16LE(0, 36); // internal attrs
        header.writeUInt32LE(0, 38); // external attrs
        header.writeUInt32LE(offset, 42);
        central.push(header, name);

        offset += local.length + name.length + payload.length;
    }
    const centralBuffer = Buffer.concat(central);
    const end = Buffer.alloc(22);
    end.writeUInt32LE(0x06054b50, 0);
    end.writeUInt16LE(0, 4);
    end.writeUInt16LE(0, 6);
    end.writeUInt16LE(sorted.length, 8);
    end.writeUInt16LE(sorted.length, 10);
    end.writeUInt32LE(centralBuffer.length, 12);
    end.writeUInt32LE(offset, 16);
    end.writeUInt16LE(0, 20);
    return Buffer.concat([...chunks, centralBuffer, end]);
}

// ---------------------------------------------------------------------------
// seed resolution (--resolve)
// ---------------------------------------------------------------------------

function betterSeed(candidate, current) {
    const left = CATEGORY_PRIORITY.get(candidate.category) ?? 99;
    const right = CATEGORY_PRIORITY.get(current.category) ?? 99;
    if (left !== right) return left < right;
    return candidate.weight > current.weight;
}

/** Squeezes the observed weight range into [MIN_WEIGHT, MAX_WEIGHT]. */
function normalizeWeights(rows) {
    if (rows.length === 0) return rows;
    let min = Infinity;
    let max = -Infinity;
    for (const row of rows) {
        min = Math.min(min, row.weight);
        max = Math.max(max, row.weight);
    }
    const span = max - min;
    if (span <= 0) return rows.map((row) => ({ ...row, weight: 1.0 }));
    return rows.map((row) => ({
        ...row,
        weight: MIN_WEIGHT + ((row.weight - min) / span) * (MAX_WEIGHT - MIN_WEIGHT),
    }));
}

/** Merges every seed file, resolves missing pinyin, dedupes by word, normalizes weights. */
function mergeSeedRows() {
    const lexicon = loadLexiconPinyin();
    const overrides = loadOverrides();
    const rows = readSeedFiles();
    const missing = [];
    const best = new Map();
    for (const row of rows) {
        const pinyin =
            row.pinyin ??
            overrides.get(row.word) ??
            lexicon.get(row.word) ??
            (/^[a-z]+$/.test(row.word) ? row.word : null);
        if (!pinyin || !isValidPinyin(pinyin)) {
            missing.push(row.word);
            continue;
        }
        const entry = { ...row, pinyin };
        const current = best.get(row.word);
        if (!current || betterSeed(entry, current)) best.set(row.word, entry);
    }
    const merged = normalizeWeights([...best.values()]).sort((left, right) =>
        left.pinyin < right.pinyin ? -1 : left.pinyin > right.pinyin ? 1 : left.word < right.word ? -1 : 1,
    );
    const duplicates = rows.length - missing.length - merged.length;
    return { rows: merged, missing, duplicates };
}

function resolveSeed() {
    const { rows, missing, duplicates } = mergeSeedRows();

    const header = [
        "# 热词种子表（由 build_pack.mjs --resolve 生成，勿手改）",
        "# word<TAB>pinyin<TAB>weight<TAB>category",
        "# 拼音来自 seeds 自带列 + t9-full 词库 + pinyin-overrides.tsv；缺拼音的条目见 --resolve 报告",
    ];
    const body = rows.map(
        (row) => `${row.word}\t${row.pinyin}\t${formatWeight(row.weight)}\t${row.category}`,
    );
    writeFileSync(SEED, [...header, ...body, ""].join("\n"), "utf8");

    const byCategory = new Map();
    for (const row of rows) byCategory.set(row.category, (byCategory.get(row.category) ?? 0) + 1);
    console.log(`seed   : ${rows.length} rows -> ${relative(ROOT, SEED)}`);
    console.log(`         ${[...byCategory].map(([name, count]) => `${name} ${count}`).join(", ")}`);
    if (missing.length) {
        console.log(`missing: ${missing.length} words without pinyin (add to pinyin-overrides.tsv or a 4-column row)`);
        for (const word of missing.slice(0, 40)) console.log(`         ${word}`);
    }
    if (duplicates) console.log(`dupes  : ${duplicates} duplicate rows dropped (category priority, then weight)`);
    if (rows.length < MIN_WORDS) fail(`seed has ${rows.length} rows, expected at least ${MIN_WORDS}`);
    if (rows.length > MAX_WORDS) fail(`seed has ${rows.length} rows, expected at most ${MAX_WORDS}`);
    return rows;
}

// ---------------------------------------------------------------------------
// seed parsing + pack assembly
// ---------------------------------------------------------------------------

function readSeed() {
    const { rows, missing } = mergeSeedRows();
    if (missing.length) {
        console.warn(`build_pack: warning: ${missing.length} seed rows dropped (no pinyin)`);
    }
    if (rows.length < MIN_WORDS) fail(`seed has ${rows.length} words, expected at least ${MIN_WORDS}`);
    if (rows.length > MAX_WORDS) fail(`seed has ${rows.length} words, expected at most ${MAX_WORDS}`);
    return rows;
}

function buildWordsTsv(words) {
    const lines = words.map((row) => `${row.word}\t${row.pinyin}\t${formatWeight(row.weight)}\t${row.category}`);
    return Buffer.from(lines.join("\n") + "\n", "utf8");
}

function buildManifest(wordCount, wordsBytes) {
    const manifest = {
        format: FORMAT,
        formatVersion: FORMAT_VERSION,
        id: PACK_ID,
        name: PACK_NAME,
        version: PACK_VERSION,
        wordCount,
        files: {
            [WORDS_NAME]: {
                sha256: sha256(wordsBytes),
                bytes: wordsBytes.length,
            },
        },
        bytes: wordsBytes.length,
    };
    return Buffer.from(JSON.stringify(manifest, null, 2) + "\n", "utf8");
}

function buildPack() {
    const words = readSeed();
    const wordsBytes = buildWordsTsv(words);
    const manifestBytes = buildManifest(words.length, wordsBytes);
    const zip = zipBuffer([
        { name: MANIFEST_NAME, data: manifestBytes },
        { name: WORDS_NAME, data: wordsBytes },
    ]);
    const merged = wordsBytes;
    const meta = {
        format: FORMAT,
        formatVersion: FORMAT_VERSION,
        id: PACK_ID,
        name: PACK_NAME,
        version: PACK_VERSION,
        wordCount: words.length,
        wordsSha256: sha256(wordsBytes),
        wordsBytes: wordsBytes.length,
        packSha256: sha256(zip),
        packBytes: zip.length,
        categories: Object.fromEntries(
            CATEGORIES.map((category) => [category, words.filter((row) => row.category === category).length]),
        ),
    };
    return { words, wordsBytes, manifestBytes, zip, merged, meta };
}

function writeBuild(build) {
    mkdirSync(ASSET_DIR, { recursive: true });
    writeFileSync(join(ASSET_DIR, "hotword-pack-v1.zip"), build.zip);
    writeFileSync(join(ASSET_DIR, "merged.tsv"), build.merged);
    writeFileSync(join(ASSET_DIR, "pack-meta.json"), JSON.stringify(build.meta, null, 2) + "\n", "utf8");
    console.log(`pack   : ${relative(ROOT, join(ASSET_DIR, "hotword-pack-v1.zip"))} (${build.zip.length} bytes)`);
    console.log(`merged : ${relative(ROOT, join(ASSET_DIR, "merged.tsv"))} (${build.merged.length} bytes)`);
    console.log(`meta   : ${relative(ROOT, join(ASSET_DIR, "pack-meta.json"))}`);
    console.log(`words  : ${build.words.length} (${Object.entries(build.meta.categories).map(([k, v]) => `${k} ${v}`).join(", ")})`);
    if (build.zip.length >= MAX_PACK_BYTES) fail(`pack is ${build.zip.length} bytes, budget is ${MAX_PACK_BYTES}`);
    if (build.merged.length > MAX_MERGED_BYTES) {
        fail(`merged.tsv is ${build.merged.length} bytes, budget is ${MAX_MERGED_BYTES}`);
    }
}

function checkBuild(build) {
    const packPath = join(ASSET_DIR, "hotword-pack-v1.zip");
    const mergedPath = join(ASSET_DIR, "merged.tsv");
    const metaPath = join(ASSET_DIR, "pack-meta.json");
    for (const path of [packPath, mergedPath, metaPath]) {
        if (!existsSync(path)) fail(`missing ${relative(ROOT, path)} — run the build first`);
    }
    const onDiskZip = readFileSync(packPath);
    const onDiskMerged = readFileSync(mergedPath);
    if (!onDiskZip.equals(build.zip)) fail("checked-in zip differs from a fresh build (rerun without --check)");
    if (!onDiskMerged.equals(build.merged)) fail("checked-in merged.tsv differs from a fresh build");
    const meta = JSON.parse(readFileSync(metaPath, "utf8"));
    if (meta.packSha256 !== sha256(onDiskZip)) fail("pack-meta.json packSha256 does not match the zip");
    if (meta.wordsSha256 !== sha256(onDiskMerged)) fail("pack-meta.json wordsSha256 does not match merged.tsv");
    if (meta.wordCount !== build.words.length) fail("pack-meta.json wordCount does not match the seed");
    if (statSync(packPath).size >= MAX_PACK_BYTES) fail("pack exceeds the 8 MB budget");
    console.log(`check  : OK — ${build.words.length} words, pack ${onDiskZip.length} bytes, merged ${onDiskMerged.length} bytes`);
}

// ---------------------------------------------------------------------------
// entry point
// ---------------------------------------------------------------------------

function main(argv) {
    const help = argv.includes("--help") || argv.includes("-h");
    if (help) {
        console.log("Usage: node tools/hotword/build_pack.mjs [--resolve | --check]");
        return 0;
    }
    const unknown = argv.filter((arg) => !["--resolve", "--check"].includes(arg));
    if (unknown.length) {
        console.error(`build_pack: unknown argument(s): ${unknown.join(" ")}`);
        return 2;
    }
    try {
        if (argv.includes("--resolve")) {
            resolveSeed();
            return 0;
        }
        const build = buildPack();
        if (argv.includes("--check")) {
            checkBuild(build);
        } else {
            writeBuild(build);
        }
        return 0;
    } catch (error) {
        console.error(`build_pack: ${error instanceof Error ? error.message : String(error)}`);
        return 1;
    }
}

process.exit(main(process.argv.slice(2)));
