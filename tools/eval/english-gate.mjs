#!/usr/bin/env node
/**
 * English golden gate (node side).
 *
 * `CandidateGoldenTest` keeps `english` advisory: the fixture has no Latin
 * readings, so `SyllableAligner` cannot judge it. The runtime contract is the
 * 26-key Latin tail instead, and this script gates it with the same metric
 * vocabulary as `tools/eval/topk.mjs`.
 *
 * `T9EnglishSuggestions` now loads the whole 20,000-word `t9-en.txt` and
 * `LatinCandidates.extract` keeps the typed word next to the longest dictionary
 * suffix, so the runtime path and the shipped asset are the same model here.
 *
 * Usage:
 *   node tools/eval/english-gate.mjs [--verbose] [--runtime-only] [--asset-only]
 *
 * Exit codes: 0 both models above their floors, 1 below a floor, 2 usage/IO.
 */
import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const EXPORT = resolve(ROOT, "tools/eval/english-export.mjs");
const TOPK = resolve(ROOT, "tools/eval/topk.mjs");

// Measured on 2026-11-30 over the 77 english rows (see ENGLISH-GOLDEN.md).
// Floor = measured - 0.02, truncated to two decimals.
// The runtime keeps the whole 20,000-word asset and offers the typed word as well as the
// longest dictionary suffix, so the old "shipping code vs shipped asset" split is gone and a
// single model is gated here.
const MODELS = [
    {
        name: "runtime",
        args: ["--max-words", "20000"],
        top1: 0.87,
        top3: 0.87,
        measured: "0.8961 / 0.8961",
    },
];

const args = process.argv.slice(2);
const verbose = args.includes("--verbose");
const only = args.includes("--runtime-only") || args.includes("--asset-only") ? "runtime" : null;
for (const arg of args) {
    if (!["--verbose", "--runtime-only", "--asset-only"].includes(arg)) {
        console.error(`error: unknown argument ${arg}`);
        console.error("usage: node tools/eval/english-gate.mjs [--verbose] [--runtime-only] [--asset-only]");
        process.exit(2);
    }
}

const work = mkdtempSync(join(tmpdir(), "english-gate-"));
let failed = false;
try {
    for (const model of MODELS) {
        if (only && only !== model.name) continue;
        const exportPath = join(work, `${model.name}.tsv`);
        const exported = spawnSync(process.execPath, [EXPORT, ...model.args, "--out", exportPath], {
            cwd: ROOT,
            encoding: "utf8",
        });
        if (exported.status !== 0) {
            process.stdout.write(exported.stdout ?? "");
            process.stderr.write(exported.stderr ?? "");
            console.error(`english ${model.name}: export failed`);
            failed = true;
            continue;
        }
        const scored = spawnSync(
            process.execPath,
            [
                TOPK,
                "--export",
                exportPath,
                "--gate",
                "english",
                "--min-top1",
                String(model.top1),
                "--min-top3",
                String(model.top3),
                ...(verbose ? ["--verbose"] : []),
            ],
            { cwd: ROOT, encoding: "utf8" },
        );
        console.log(`english ${model.name} (measured ${model.measured}, floor ${model.top1.toFixed(2)}/${model.top3.toFixed(2)})`);
        const lines = (scored.stdout ?? "").split(/\r?\n/).filter((line) => line.startsWith("rows=") || line.startsWith("gate["));
        for (const line of lines) console.log(`  ${line}`);
        console.log(`  ${scored.status === 0 ? "PASS" : "FAIL"}`);
        if (scored.status !== 0) {
            process.stdout.write(scored.stdout ?? "");
            process.stderr.write(scored.stderr ?? "");
            failed = true;
        }
    }
} finally {
    try {
        rmSync(work, { recursive: true, force: true });
    } catch {
        // temp cleanup must not mask the gate result
    }
}

process.exit(failed ? 1 : 0);
