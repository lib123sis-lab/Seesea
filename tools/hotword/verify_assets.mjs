#!/usr/bin/env node
/**
 * Verifies the checked-in hotword assets without running the Android build.
 *
 * Checks
 *   1. the zip holds exactly `manifest.json` and `words.tsv`;
 *   2. manifest sha256/bytes/wordCount match the embedded words.tsv;
 *   3. `merged.tsv` is byte-identical to the embedded words.tsv;
 *   4. `pack-meta.json` sha256/bytes/wordCount match the files on disk;
 *   5. every merged row is `word<TAB>pinyin<TAB>weight<TAB>category` with a known
 *      category, a lowercase pinyin, a weight in [0.4, 2.0] and a unique word;
 *   6. the pack stays inside the 8 MB / 2 MB budgets and holds at least 5000 words.
 *
 * Usage: node tools/hotword/verify_assets.mjs
 * Exit codes: 0 = ok, 1 = verification failure, 2 = usage error.
 */
import { createHash } from "node:crypto";
import { readFileSync, statSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { inflateRawSync } from "node:zlib";
import { parsePackRow } from "./row_contract.mjs";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const ASSET_DIR = join(ROOT, "app/src/main/assets/hotword");
const ZIP_PATH = join(ASSET_DIR, "hotword-pack-v1.zip");
const MERGED_PATH = join(ASSET_DIR, "merged.tsv");
const META_PATH = join(ASSET_DIR, "pack-meta.json");

const FORMAT = "hotword-pack/v1";
const FORMAT_VERSION = 1;
const MAX_PACK_BYTES = 8 * 1024 * 1024;
const MAX_MERGED_BYTES = 2 * 1024 * 1024;
const MIN_WORDS = 5000;

function fail(message) {
    console.error(`verify_assets: ${message}`);
    process.exit(1);
}

function sha256(buffer) {
    return createHash("sha256").update(buffer).digest("hex");
}

/** Minimal zip reader: central directory -> local headers -> inflated payloads. */
function readZip(buffer) {
    let eocd = -1;
    for (let offset = buffer.length - 22; offset >= 0; offset -= 1) {
        if (buffer.readUInt32LE(offset) === 0x06054b50) {
            eocd = offset;
            break;
        }
    }
    if (eocd < 0) fail("zip: end of central directory not found");
    const count = buffer.readUInt16LE(eocd + 10);
    const start = buffer.readUInt32LE(eocd + 16);
    const entries = new Map();
    let cursor = start;
    for (let index = 0; index < count; index += 1) {
        if (buffer.readUInt32LE(cursor) !== 0x02014b50) fail("zip: bad central directory entry");
        const method = buffer.readUInt16LE(cursor + 10);
        const compressedSize = buffer.readUInt32LE(cursor + 20);
        const rawSize = buffer.readUInt32LE(cursor + 24);
        const nameLength = buffer.readUInt16LE(cursor + 28);
        const extraLength = buffer.readUInt16LE(cursor + 30);
        const commentLength = buffer.readUInt16LE(cursor + 32);
        const localOffset = buffer.readUInt32LE(cursor + 42);
        const name = buffer.toString("utf8", cursor + 46, cursor + 46 + nameLength);
        if (buffer.readUInt32LE(localOffset) !== 0x04034b50) fail(`zip: bad local header for ${name}`);
        const localNameLength = buffer.readUInt16LE(localOffset + 26);
        const localExtraLength = buffer.readUInt16LE(localOffset + 28);
        const dataStart = localOffset + 30 + localNameLength + localExtraLength;
        const payload = buffer.subarray(dataStart, dataStart + compressedSize);
        const data = method === 0 ? payload : method === 8 ? inflateRawSync(payload) : null;
        if (!data) fail(`zip: unsupported compression method ${method} for ${name}`);
        if (data.length !== rawSize) fail(`zip: size mismatch for ${name}`);
        if (entries.has(name)) fail(`zip: duplicate entry ${name}`);
        entries.set(name, data);
        cursor += 46 + nameLength + extraLength + commentLength;
    }
    return entries;
}

function main(argv) {
    if (argv.includes("--help") || argv.includes("-h")) {
        console.log("Usage: node tools/hotword/verify_assets.mjs");
        return 0;
    }
    if (argv.length) {
        console.error(`verify_assets: unknown argument(s): ${argv.join(" ")}`);
        return 2;
    }
    try {
        const zipBytes = readFileSync(ZIP_PATH);
        if (zipBytes.length >= MAX_PACK_BYTES) fail(`pack is ${zipBytes.length} bytes, budget is ${MAX_PACK_BYTES}`);
        const entries = readZip(zipBytes);
        const names = [...entries.keys()].sort();
        if (names.length !== 2 || names[0] !== "manifest.json" || names[1] !== "words.tsv") {
            fail(`unexpected zip entries: ${names.join(", ")}`);
        }

        const manifestBytes = entries.get("manifest.json");
        const wordsBytes = entries.get("words.tsv");
        let manifest;
        try {
            manifest = JSON.parse(manifestBytes.toString("utf8"));
        } catch {
            fail("manifest.json is not valid JSON");
        }
        if (manifest.format !== FORMAT) fail(`manifest.format is ${manifest.format}`);
        if (manifest.formatVersion !== FORMAT_VERSION) fail(`manifest.formatVersion is ${manifest.formatVersion}`);
        if (typeof manifest.id !== "string" || !/^[a-z0-9][a-z0-9._-]{0,63}$/.test(manifest.id)) {
            fail("manifest.id is invalid");
        }
        if (typeof manifest.name !== "string" || !manifest.name.trim() || manifest.name.length > 64) {
            fail("manifest.name is invalid");
        }
        if (typeof manifest.version !== "string" || !/^[0-9][0-9A-Za-z._-]{0,31}$/.test(manifest.version)) {
            fail("manifest.version is invalid");
        }
        if (typeof manifest.bytes !== "number" || manifest.bytes !== wordsBytes.length) {
            fail(`manifest.bytes ${manifest.bytes} does not match words.tsv ${wordsBytes.length}`);
        }
        const file = manifest.files?.["words.tsv"];
        if (!file) fail("manifest.files['words.tsv'] is missing");
        if (file.bytes !== wordsBytes.length) fail(`manifest.files.bytes ${file.bytes} != ${wordsBytes.length}`);
        if (file.sha256 !== sha256(wordsBytes)) fail("manifest.files.sha256 does not match words.tsv");

        const mergedBytes = readFileSync(MERGED_PATH);
        if (mergedBytes.length > MAX_MERGED_BYTES) fail("merged.tsv exceeds the 2 MB budget");
        if (!mergedBytes.equals(wordsBytes)) fail("merged.tsv differs from the zip payload");

        const meta = JSON.parse(readFileSync(META_PATH, "utf8"));
        if (meta.packSha256 !== sha256(zipBytes)) fail("pack-meta.json packSha256 does not match the zip");
        if (meta.packBytes !== zipBytes.length) fail("pack-meta.json packBytes does not match the zip");
        if (meta.wordsSha256 !== sha256(mergedBytes)) fail("pack-meta.json wordsSha256 does not match merged.tsv");
        if (meta.wordsBytes !== mergedBytes.length) fail("pack-meta.json wordsBytes does not match merged.tsv");

        const words = [];
        const seen = new Set();
        mergedBytes
            .toString("utf8")
            .split("\n")
            .forEach((line, index) => {
                if (!line.trim() || line.trimStart().startsWith("#")) return;
                const where = `merged.tsv:${index + 1}`;
                const row = parsePackRow(line);
                if (row === null) fail(`${where}: invalid v1 row`);
                if (row.weight < 0.4 || row.weight > 2.0) {
                    fail(`${where}: weight ${row.weight} outside [0.4, 2.0]`);
                }
                if (seen.has(row.word)) fail(`${where}: duplicate word "${row.word}"`);
                seen.add(row.word);
                words.push(row);
            });

        if (words.length !== manifest.wordCount) {
            fail(`manifest.wordCount ${manifest.wordCount} does not match ${words.length} rows`);
        }
        if (meta.wordCount !== words.length) fail(`pack-meta.json wordCount ${meta.wordCount} != ${words.length}`);
        if (words.length < MIN_WORDS) fail(`only ${words.length} words, expected at least ${MIN_WORDS}`);
        if (statSync(MERGED_PATH).size !== mergedBytes.length) fail("merged.tsv changed while verifying");

        const byCategory = new Map();
        for (const row of words) byCategory.set(row.category, (byCategory.get(row.category) ?? 0) + 1);
        console.log(
            `verify : OK — ${words.length} words, pack ${zipBytes.length} bytes, merged ${mergedBytes.length} bytes`,
        );
        console.log(`         ${[...byCategory].map(([name, count]) => `${name} ${count}`).join(", ")}`);
        return 0;
    } catch (error) {
        console.error(`verify_assets: ${error instanceof Error ? error.message : String(error)}`);
        return 1;
    }
}

process.exit(main(process.argv.slice(2)));
