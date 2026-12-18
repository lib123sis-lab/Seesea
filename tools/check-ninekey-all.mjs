#!/usr/bin/env node
/*
 * One-command gate for the ninekey t9 assets.
 *
 * Chains the generators, the asset checker and the schema verifier so a single
 * command answers "are the ninekey assets consistent, complete and shaped as
 * declared?". Steps that need the 68 MB source text (`work/t9-all.txt`) and its
 * weights are reported incomplete when those files are absent, while the
 * shipped-asset checks still run. Missing steps produce exit 2, not a full pass.
 *
 * Steps:
 *   1 assets-descriptor  node   tools/check-ninekey-assets.mjs --check
 *   2 index-generator    python tools/gen_t9_index.py --check
 *   3 asset-cases        python tools/verify_t9_assets.py --skip-descriptor
 *   4 schema-verifier    python tools/verify_t9_schema.py --quiet
 *   5 shards-generator   node   tools/gen_t9_all_shards.mjs --check --in <txt>
 *   6 packed-verify      node   tools/pack_t9_all.mjs --in <txt> --verify
 *
 * Usage:
 *   node tools/check-ninekey-all.mjs
 *   node tools/check-ninekey-all.mjs --python /path/to/python --txt work/t9-all.txt
 *   node tools/check-ninekey-all.mjs --json --keep-going --verbose
 */
import { spawnSync } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");
// gen_t9_index.py resolves its default corpora from the checkout's parent workspace.
const INDEX_WORKSPACE = dirname(ROOT);
const NODE = process.execPath;
const PINYIN = join(ROOT, "app/src/main/assets/usr/share/fcitx5/pinyin");
const IDX = join(PINYIN, "t9-all.idx");
const INDEX_TXT = join(PINYIN, "t9-index.txt");
const FULL_TXT = join(PINYIN, "t9-full.txt");

function parseArgs(argv) {
  const options = {
    python: null,
    txt: join(ROOT, "work", "t9-all.txt"),
    weights: null,
    keepGoing: false,
    json: false,
    verbose: false,
    list: false,
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "--python") options.python = argv[++i];
    else if (arg === "--txt") options.txt = resolve(argv[++i]);
    else if (arg === "--weights") options.weights = resolve(argv[++i]);
    else if (arg === "--keep-going") options.keepGoing = true;
    else if (arg === "--json") options.json = true;
    else if (arg === "--verbose") options.verbose = true;
    else if (arg === "--list") options.list = true;
    else if (arg === "--help" || arg === "-h") {
      console.log("usage: node tools/check-ninekey-all.mjs [--python PATH] [--txt FILE] [--weights FILE] [--keep-going] [--json] [--verbose] [--list]");
      process.exit(0);
    } else throw new Error(`unknown argument ${arg}`);
  }
  return options;
}

function rel(path) {
  return relative(ROOT, path).split("\\").join("/");
}

function whichPython(explicit) {
  const candidates = [explicit, process.env.PYTHON, "python3", "python"].filter(Boolean);
  for (const candidate of candidates) {
    const probe = spawnSync(candidate, ["--version"], { encoding: "utf8" });
    const text = `${probe.stdout ?? ""}${probe.stderr ?? ""}`;
    if (!probe.error && probe.status === 0 && /Python 3\./.test(text)) return candidate;
  }
  return null;
}

function buildSteps(options, python) {
  const txt = options.txt;
  const weights = options.weights ?? join(dirname(txt), "t9-all.weights.tsv");
  const haveTxt = existsSync(txt);
  const haveWeights = existsSync(weights);
  const missingTxt = `missing ${rel(txt)}`;
  const missingWeights = `missing ${rel(weights)}`;
  // gen_t9_index.py needs the full corpus set; when a big intermediate is gone
  // (e.g. sogou-v3-ext/sogou-extended.txt) it exits 2 before comparing. Skip the
  // generator step instead of failing, mirroring the txt/weights handling below.
  const indexSources = [
    join(INDEX_WORKSPACE, "work", "t9-corpus6.txt"),
    join(INDEX_WORKSPACE, "lexicon-t7", "out", "sogou-v3", "source", "sogou-cn.txt"),
    join(INDEX_WORKSPACE, "lexicon-t7", "out", "sogou-v3-ext", "sogou-extended.txt"),
    join(INDEX_WORKSPACE, "dictionary-private-source-20261023", "sogou-import-test", "official-hotwords.txt"),
  ];
  const missingIndexSource = indexSources.find((path) => !existsSync(path));

  let idxSource = null;
  try {
    idxSource = readFileSync(IDX, "utf8");
  } catch {
    idxSource = null;
  }
  const idxHasSource = Boolean(idxSource && /^sourceSha256=/m.test(idxSource));

  const temp = mkdtempSync(join(tmpdir(), "t9-all-gate-"));
  const schemaArgs = ["tools/verify_t9_schema.py", "--quiet"];
  if (idxHasSource && haveTxt) schemaArgs.push("--source-txt", txt);

  const steps = [
    {
      name: "assets-descriptor",
      cmd: NODE,
      args: ["tools/check-ninekey-assets.mjs", "--check"],
    },
    {
      name: "index-generator",
      cmd: python,
      args: ["tools/gen_t9_index.py", "--check", "--out-index", INDEX_TXT, "--out-full", FULL_TXT],
      skip: !python
        ? "no python 3 interpreter (pass --python)"
        : missingIndexSource
          ? `missing ${rel(missingIndexSource)}`
          : null,
    },
    {
      name: "asset-cases",
      cmd: python,
      args: ["tools/verify_t9_assets.py", "--skip-descriptor"],
      skip: python ? null : "no python 3 interpreter (pass --python)",
    },
    {
      name: "schema-verifier",
      cmd: python,
      args: schemaArgs,
      skip: python ? null : "no python 3 interpreter (pass --python)",
    },
    {
      name: "shards-generator",
      cmd: NODE,
      args: ["tools/gen_t9_all_shards.mjs", "--check", "--in", txt],
      skip: haveTxt ? null : missingTxt,
    },
    {
      name: "packed-verify",
      cmd: NODE,
      args: [
        "tools/pack_t9_all.mjs",
        "--in", txt,
        "--out", join(temp, "t9-all.t9a"),
        "--weights", weights,
        "--verify",
        "--json",
      ],
      skip: haveTxt && haveWeights ? null : (haveTxt ? missingWeights : missingTxt),
    },
  ];
  return { steps, cleanup: () => rmSync(temp, { recursive: true, force: true }) };
}

function main() {
  let options;
  try {
    options = parseArgs(process.argv.slice(2));
  } catch (error) {
    console.error(`check-ninekey-all: ${error.message}`);
    return 2;
  }
  const python = whichPython(options.python);
  const { steps, cleanup } = buildSteps(options, python);

  if (options.list) {
    for (const step of steps) {
      const state = step.skip ? `skip (${step.skip})` : "run";
      console.log(`${step.name}: ${state}`);
    }
    cleanup();
    return 0;
  }

  const started = Date.now();
  const results = [];
  let failed = 0;
  try {
  for (let index = 0; index < steps.length; index++) {
    const step = steps[index];
    const label = `${index + 1}/${steps.length} ${step.name}`;
    if (step.skip) {
      results.push({ name: step.name, status: "skip", reason: step.skip, seconds: 0 });
      if (!options.json) console.log(`skip ${label} (${step.skip})`);
      continue;
    }
    const now = Date.now();
    const run = spawnSync(step.cmd, step.args, {
      cwd: ROOT,
      encoding: "utf8",
      maxBuffer: 128 * 1024 * 1024,
    });
    const seconds = Number(((Date.now() - now) / 1000).toFixed(1));
    const ok = run.status === 0;
    results.push({
      name: step.name,
      status: ok ? "pass" : "fail",
      seconds,
      stdout: run.stdout ?? "",
      stderr: run.stderr ?? "",
      exit: run.status,
    });
    if (ok) {
      if (!options.json) console.log(`ok   ${label} (${seconds}s)`);
      if (options.verbose) printTail(run.stdout);
    } else {
      failed++;
      if (!options.json) {
        console.error(`FAIL ${label} (${seconds}s)`);
        printTail(run.stderr || run.stdout, 40);
      }
      if (!options.keepGoing) break;
    }
  }
  } finally {
    cleanup();
  }

  const elapsed = Number(((Date.now() - started) / 1000).toFixed(1));
  const ran = results.filter((r) => r.status !== "skip");
  const passed = ran.filter((r) => r.status === "pass").length;
  const skipped = results.filter((r) => r.status === "skip").length;
  const incomplete = failed === 0 && (skipped > 0 || ran.length === 0);
  const ok = failed === 0 && !incomplete;

  if (options.json) {
    console.log(JSON.stringify({ ok, incomplete, passed, failed, skipped, total: steps.length, seconds: elapsed, steps: results }, null, 2));
  } else {
    const verdict = ok ? "PASS" : incomplete ? "INCOMPLETE" : "FAIL";
    console.log(`${verdict}: ${passed}/${steps.length} steps passed, ${skipped} skipped, ${elapsed}s`);
    if (failed > 0) console.error("run `node tools/check-ninekey-all.mjs --verbose` for full output");
  }
  return ok ? 0 : incomplete ? 2 : 1;
}

function printTail(text, lines = 8) {
  if (!text) return;
  const rows = text.replace(/\s+$/, "").split(/\r?\n/);
  for (const row of rows.slice(-lines)) console.log(`     ${row}`);
}

try {
  process.exit(main());
} catch (error) {
  console.error(`check-ninekey-all: ${error.message}`);
  process.exit(2);
}
