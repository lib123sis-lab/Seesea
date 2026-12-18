#!/usr/bin/env node
/**
 * Mines extra hotword seeds from the dictionaries that ship next to this checkout.
 *
 * The two source files are Sogou-shaped `word<TAB>pinyin<TAB>score` tables:
 *
 *   ../dictionary-resources-20261024/sogou-v2/package/source/sogou-places.txt
 *   ../dictionary-private-source-20261023/sogou-import-test/official-hotwords.txt
 *
 * Everything they contain is already curated (places / general hot words), so the
 * mined rows are written with an explicit pinyin column and a weight below the
 * hand-written seeds; `build_pack.mjs` keeps the curated row when both exist.
 *
 * Output
 *   tools/hotword/seeds/mined-places.tsv     word<TAB>pinyin<TAB>0.9<TAB>地名
 *   tools/hotword/seeds/mined-general.tsv    word<TAB>pinyin<TAB>0.8<TAB>综合
 *
 * Usage: node tools/hotword/mine_seeds.mjs [--check]
 *   (default)  rewrite both mined files
 *   --check    build in memory and verify the checked-in files match
 *
 * Exit codes: 0 = ok, 1 = source/verification failure, 2 = usage error.
 */
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const WORKSPACE = resolve(ROOT, "..");
const SEEDS_DIR = join(ROOT, "tools/hotword/seeds");

const SOURCES = [
    {
        path: join(WORKSPACE, "dictionary-resources-20261024/sogou-v2/package/source/sogou-places.txt"),
        out: join(SEEDS_DIR, "mined-places.tsv"),
        category: "地名",
        weight: 0.9,
        header: "# 地名（从 sogou-places.txt 挖取，勿手改；node tools/hotword/mine_seeds.mjs）",
    },
    {
        path: join(WORKSPACE, "dictionary-private-source-20261023/sogou-import-test/official-hotwords.txt"),
        out: join(SEEDS_DIR, "mined-general.tsv"),
        category: "综合",
        weight: 0.8,
        header: "# 综合热词（从 official-hotwords.txt 挖取，勿手改；node tools/hotword/mine_seeds.mjs）",
    },
];

const WORD_PATTERN = /^[\u4e00-\u9fff]{2,10}$/;
const MIN_WORDS = 500;

function fail(message) {
    console.error(`mine_seeds: ${message}`);
    process.exit(1);
}

function normalizePinyin(raw) {
    return raw
        .trim()
        .toLowerCase()
        .replace(/['’\s]/g, "");
}

function mine(source) {
    if (!existsSync(source.path)) fail(`missing source ${source.path}`);
    const words = new Map();
    let skipped = 0;
    for (const line of readFileSync(source.path, "utf8").split("\n")) {
        if (!line.trim() || line.startsWith("#")) continue;
        const cells = line.split("\t");
        if (cells.length < 2) {
            skipped += 1;
            continue;
        }
        const word = cells[0].trim();
        const pinyin = normalizePinyin(cells[1]);
        if (!WORD_PATTERN.test(word) || !/^[a-z]{1,40}$/.test(pinyin)) {
            skipped += 1;
            continue;
        }
        const current = words.get(word);
        // Prefer a surviving multi-syllable reading when the source repeats a word.
        if (current && current.pinyin.length >= pinyin.length) continue;
        words.set(word, { word, pinyin });
    }
    const rows = [...words.values()].sort((left, right) =>
        left.pinyin < right.pinyin ? -1 : left.pinyin > right.pinyin ? 1 : left.word < right.word ? -1 : 1,
    );
    if (rows.length < MIN_WORDS) fail(`${relative(ROOT, source.path)} yielded only ${rows.length} usable words`);
    const body = rows.map((row) => `${row.word}\t${row.pinyin}\t${source.weight.toFixed(1)}\t${source.category}`);
    return { text: `${[source.header, "# word<TAB>pinyin<TAB>weight<TAB>category", ...body, ""].join("\n")}`, rows, skipped };
}

function main(argv) {
    if (argv.includes("--help") || argv.includes("-h")) {
        console.log("Usage: node tools/hotword/mine_seeds.mjs [--check]");
        return 0;
    }
    const unknown = argv.filter((arg) => arg !== "--check");
    if (unknown.length) {
        console.error(`mine_seeds: unknown argument(s): ${unknown.join(" ")}`);
        return 2;
    }
    const check = argv.includes("--check");
    try {
        for (const source of SOURCES) {
            const { text, rows, skipped } = mine(source);
            if (check) {
                if (!existsSync(source.out)) fail(`missing ${relative(ROOT, source.out)} — run without --check`);
                if (readFileSync(source.out, "utf8") !== text) {
                    fail(`${relative(ROOT, source.out)} is stale — rerun without --check`);
                }
                console.log(`check  : OK — ${relative(ROOT, source.out)} (${rows.length} words)`);
            } else {
                writeFileSync(source.out, text, "utf8");
                console.log(`mined  : ${relative(ROOT, source.out)} (${rows.length} words, ${skipped} skipped)`);
            }
        }
        return 0;
    } catch (error) {
        console.error(`mine_seeds: ${error instanceof Error ? error.message : String(error)}`);
        return 1;
    }
}

process.exit(main(process.argv.slice(2)));
