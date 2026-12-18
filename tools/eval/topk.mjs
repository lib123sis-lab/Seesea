#!/usr/bin/env node
/**
 * Score a candidate export against the golden set.
 *
 * Golden format: `pinyin<TAB>top1<TAB>top3[,top3...]<TAB>category`
 *   - the 4th column is optional (older 3-column files are `uncategorized`)
 *   - the 3rd column lists acceptable top-3 words, comma separated
 *
 * Export format: `pinyin<TAB>cand1,cand2,...` (the order the app shows them).
 * A pinyin missing from the export counts as a miss for every metric.
 *
 * Usage:
 *   node tools/eval/topk.mjs --export out.tsv
 *        [--golden app/src/main/assets/eval/golden-candidates.tsv]
 *        [--min-top1 0.70] [--min-top3 0.90] [--min-top5 ...]
 *        [--gate word,phrase] [--category word] [--verbose] [--json]
 *        [--emit-perfect]
 *
 * Exit codes: 0 pass, 1 below threshold, 2 usage/IO error.
 */
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const DEFAULT_GOLDEN = resolve(ROOT, "app/src/main/assets/eval/golden-candidates.tsv");

function usage(message) {
    const text = [
        message ? `error: ${message}` : "",
        "usage: node tools/eval/topk.mjs --export <file> [options]",
        "  --golden <file>     golden tsv (default: app/src/main/assets/eval/golden-candidates.tsv)",
        "  --min-top1 <ratio>  minimum top-1 hit rate (default: 0)",
        "  --min-top3 <ratio>  minimum top-3 hit rate (default: 0)",
        "  --min-top5 <ratio>  alias of --min-top3",
        "  --gate <a,b>        categories counted by the thresholds (default: all)",
        "  --category <name>   restrict the report to one category",
        "  --verbose           print every miss",
        "  --json              machine readable result",
        "  --emit-perfect      write a perfect export for the golden set and exit",
    ].join("\n");
    console.error(text);
    process.exit(2);
}

function readText(path) {
    try {
        return readFileSync(path, "utf8");
    } catch (error) {
        usage(`cannot read ${path}: ${error.message}`);
    }
}

const args = process.argv.slice(2);
function argValue(name) {
    const index = args.indexOf(name);
    if (index < 0) return null;
    if (index + 1 >= args.length) usage(`${name} needs a value`);
    return args[index + 1];
}
function ratio(name, fallback) {
    const raw = argValue(name);
    if (raw == null) return fallback;
    const value = Number(raw);
    if (!Number.isFinite(value) || value < 0 || value > 1) usage(`${name} must be a ratio in [0,1]`);
    return value;
}

const exportPath = argValue("--export");
if (!exportPath) usage("--export is required");
const goldenPath = argValue("--golden") ?? DEFAULT_GOLDEN;
const minTop1 = ratio("--min-top1", 0);
const minTop3 = ratio("--min-top3", ratio("--min-top5", 0));
const verbose = args.includes("--verbose");
const asJson = args.includes("--json");
const emitPerfect = args.includes("--emit-perfect");
const gateCategories = (argValue("--gate") ?? "")
    .split(",")
    .map((part) => part.trim())
    .filter(Boolean);
const onlyCategory = argValue("--category");

function splitWords(value) {
    return String(value ?? "")
        .split(",")
        .map((part) => part.trim())
        .filter(Boolean);
}

const golden = [];
for (const line of readText(goldenPath).split(/\r?\n/)) {
    if (!line || line.startsWith("#")) continue;
    const cols = line.split("\t");
    if (cols.length < 3) continue;
    const pinyin = cols[0].trim();
    const top1 = cols[1].trim();
    if (!pinyin || !top1) continue;
    let top3 = splitWords(cols[2]);
    if (top3.length === 0) top3 = [top1];
    const category = (cols[3] ?? "uncategorized").trim() || "uncategorized";
    golden.push({ pinyin, top1, top3, category });
}

if (emitPerfect) {
    const lines = golden.map((row) => `${row.pinyin}\t${[row.top1, ...row.top3.filter((word) => word !== row.top1)].join(",")}`);
    writeFileSync(resolve(ROOT, exportPath), `${lines.join("\n")}\n`, "utf8");
    console.log(`wrote ${lines.length} rows to ${exportPath}`);
    process.exit(0);
}

const exportRank = new Map();
for (const line of readText(exportPath).split(/\r?\n/)) {
    if (!line || line.startsWith("#")) continue;
    const bar = line.indexOf("\t");
    if (bar <= 0) continue;
    const pinyin = line.slice(0, bar).trim();
    const words = line.slice(bar + 1).split(",").map((part) => part.trim()).filter(Boolean);
    if (!pinyin) continue;
    exportRank.set(pinyin, words);
}

const summary = { rows: 0, top1: 0, top3: 0, top5: 0, mrr: 0 };
const categories = new Map();
const misses = [];

for (const row of golden) {
    if (onlyCategory && row.category !== onlyCategory) continue;
    const words = exportRank.get(row.pinyin) ?? [];
    const rank = words.indexOf(row.top1);
    // Fixture semantics: top-1 means the expected word is literally first, while
    // top-3 means *any* acceptable word (the 3rd column) is in the first three
    // slots. See GoldenScoring in the Kotlin harness for the same rule.
    const accepted = new Set(row.top3.length === 0 ? [row.top1] : row.top3);
    accepted.add(row.top1);
    const passTop1 = rank === 0;
    const passTop3 = words.slice(0, 3).some((word) => accepted.has(word));
    const passTop5 = words.slice(0, 5).some((word) => accepted.has(word));

    summary.rows += 1;
    if (passTop1) summary.top1 += 1;
    if (passTop3) summary.top3 += 1;
    if (passTop5) summary.top5 += 1;
    summary.mrr += rank >= 0 ? 1 / (rank + 1) : 0;

    if (!categories.has(row.category)) {
        categories.set(row.category, { rows: 0, top1: 0, top3: 0 });
    }
    const bucket = categories.get(row.category);
    bucket.rows += 1;
    if (passTop1) bucket.top1 += 1;
    if (passTop3) bucket.top3 += 1;

    if (!passTop3 || verbose) {
        misses.push({
            pinyin: row.pinyin,
            expected: row.top1,
            category: row.category,
            rank: rank + 1,
            got: words.slice(0, 5).join(" / "),
        });
    }
}

const ratioOf = (hit, rows) => (rows === 0 ? 0 : hit / rows);
const gated = (row) => gateCategories.length === 0 || gateCategories.includes(row.category);
// The gate may be a subset, so recompute over it.
const gateTotals = { rows: 0, top1: 0, top3: 0 };
for (const row of golden) {
    if (onlyCategory && row.category !== onlyCategory) continue;
    if (!gated(row)) continue;
    const words = exportRank.get(row.pinyin) ?? [];
    const rank = words.indexOf(row.top1);
    const accepted = new Set(row.top3.length === 0 ? [row.top1] : row.top3);
    accepted.add(row.top1);
    gateTotals.rows += 1;
    if (rank === 0) gateTotals.top1 += 1;
    if (words.slice(0, 3).some((word) => accepted.has(word))) gateTotals.top3 += 1;
}

const result = {
    rows: summary.rows,
    top1: ratioOf(summary.top1, summary.rows),
    top3: ratioOf(summary.top3, summary.rows),
    top5: ratioOf(summary.top5, summary.rows),
    mrr: summary.rows === 0 ? 0 : summary.mrr / summary.rows,
    gate: { categories: gateCategories, rows: gateTotals.rows, top1: ratioOf(gateTotals.top1, gateTotals.rows), top3: ratioOf(gateTotals.top3, gateTotals.rows) },
    categories: Object.fromEntries(
        [...categories.entries()]
            .sort(([a], [b]) => a.localeCompare(b))
            .map(([name, bucket]) => [name, { rows: bucket.rows, top1: ratioOf(bucket.top1, bucket.rows), top3: ratioOf(bucket.top3, bucket.rows) }]),
    ),
    misses,
};

const failed = result.gate.top1 < minTop1 - 1e-9 || result.gate.top3 < minTop3 - 1e-9;

if (asJson) {
    console.log(JSON.stringify({ ...result, minTop1, minTop3, passed: !failed }, null, 2));
} else {
    console.log(`golden ${goldenPath}`);
    console.log(`export ${exportPath}`);
    console.log(`rows=${result.rows} top1=${result.top1.toFixed(4)} top3=${result.top3.toFixed(4)} top5=${result.top5.toFixed(4)} mrr=${result.mrr.toFixed(4)}`);
    console.log("category               rows    top1    top3");
    for (const [name, bucket] of Object.entries(result.categories)) {
        console.log(`${name.padEnd(20)} ${String(bucket.rows).padStart(6)} ${bucket.top1.toFixed(4)} ${bucket.top3.toFixed(4)}`);
    }
    if (gateCategories.length > 0) {
        console.log(`gate[${gateCategories.join(",")}] rows=${result.gate.rows} top1=${result.gate.top1.toFixed(4)} top3=${result.gate.top3.toFixed(4)}`);
    }
    console.log(`min-top1=${minTop1.toFixed(2)} min-top3=${minTop3.toFixed(2)} -> ${failed ? "FAIL" : "PASS"}`);
    if (verbose) {
        for (const miss of result.misses) {
            console.log(`  miss ${miss.category} ${miss.pinyin} want="${miss.expected}" rank=${miss.rank} got=[${miss.got}]`);
        }
    } else if (result.misses.length > 0) {
        console.log(`misses=${result.misses.length} (use --verbose to list them)`);
    }
}

process.exit(failed ? 1 : 0);
