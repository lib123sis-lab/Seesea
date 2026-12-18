#!/usr/bin/env node
// Generate a user-readable release-notes draft from git history (K.308).
//
// Usage:
//   node tools/release-notes.mjs --from v0.6.1-... [--to HEAD] [--out notes.md]
//        [--version 0.6.2] [--ninekey-only]
//
// Reads `git log` in the current repo. Groups conventional-commit subjects,
// puts 九键 items in their own section (the plan asks for a nine-key fix list),
// and writes Markdown suitable for pasting into a GitHub Release.
//
// Exit codes: 0 ok, 2 usage, 3 git error.

import { execFileSync } from "node:child_process";
import { writeFileSync } from "node:fs";

function die(code, message) {
  console.error(`error: ${message}`);
  process.exit(code);
}

function parseArgs(argv) {
  const out = { from: null, to: "HEAD", out: null, version: null, ninekeyOnly: false };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    const next = () => {
      const value = argv[++i];
      if (value === undefined) die(2, `missing value for ${arg}`);
      return value;
    };
    if (arg === "--from") out.from = next();
    else if (arg === "--to") out.to = next();
    else if (arg === "--out") out.out = next();
    else if (arg === "--version") out.version = next();
    else if (arg === "--ninekey-only") out.ninekeyOnly = true;
    else if (arg === "-h" || arg === "--help") {
      console.log("usage: node tools/release-notes.mjs --from <ref> [--to HEAD] [--version x.y.z] [--out file.md] [--ninekey-only]");
      process.exit(0);
    } else die(2, `unknown argument: ${arg}`);
  }
  if (!out.from) die(2, "--from is required (tag or sha)");
  return out;
}

function git(args) {
  try {
    return execFileSync("git", args, { encoding: "utf8" }).trimEnd();
  } catch (error) {
    die(3, `git ${args.join(" ")} failed: ${error.message.split("\n")[0]}`);
  }
}

const NINEKEY_RE = /九键|ninekey|nine-key|nine_key|\bt9\b|NINEKEY/i;
const TYPE_LABELS = {
  feat: "新功能",
  fix: "修复",
  perf: "性能",
  refactor: "重构",
  docs: "文档",
  test: "测试",
  build: "构建",
  chore: "杂项",
  revert: "回滚",
};

function parseCommit(line) {
  const [sha, subject, ...bodyParts] = line.split("\u001f");
  const body = bodyParts.join(" ");
  const match = subject.match(/^(\w+)(?:\(([^)]+)\))?!?:\s*(.+)$/);
  const type = match && TYPE_LABELS[match[1]] ? match[1] : "other";
  return {
    sha,
    short: sha.slice(0, 7),
    subject: match ? match[3] : subject,
    raw: subject,
    scope: match?.[2] ?? "",
    type,
    body,
  };
}

function pickSection(commit, ninekeyOnly) {
  const isNineKey = NINEKEY_RE.test(commit.subject) || NINEKEY_RE.test(commit.scope);
  if (ninekeyOnly) return isNineKey ? "九键修复" : null;
  if (isNineKey) return "九键修复";
  if (commit.type === "feat") return "新功能";
  if (commit.type === "fix") return "修复";
  if (commit.type === "perf") return "性能";
  return "其它";
}

function main() {
  const opts = parseArgs(process.argv.slice(2));
  const range = `${opts.from}..${opts.to}`;
  const log = git(["log", range, "--no-merges", "--pretty=format:%H\u001f%s\u001f%b\u001e"]);
  const commits = log
    .split("\u001e")
    .map((chunk) => chunk.trim())
    .filter(Boolean)
    .map((chunk) => parseCommit(chunk.replace(/\n/g, " ")));

  if (!commits.length) die(3, `no commits in ${range}`);

  const sections = new Map();
  for (const commit of commits) {
    const section = pickSection(commit, opts.ninekeyOnly);
    if (!section) continue;
    if (!sections.has(section)) sections.set(section, []);
    sections.get(section).push(commit);
  }

  const order = ["九键修复", "新功能", "修复", "性能", "其它"];
  const lines = [];
  lines.push(`# ${opts.version ? `v${opts.version} ` : ""}发布说明（草稿）`);
  lines.push("");
  lines.push(`> 由 \`tools/release-notes.mjs\` 从 \`${range}\` 生成；共 ${commits.length} 个提交。`);
  lines.push("> 发布前请人工改写为“用户可读语言”（K.319），不要把本文件原样当 changelog。");
  lines.push("");
  for (const section of order) {
    const items = sections.get(section);
    if (!items?.length) continue;
    lines.push(`## ${section}`);
    lines.push("");
    for (const item of items) {
      const scope = item.scope ? `**${item.scope}**：` : "";
      lines.push(`- ${scope}${item.subject}（\`${item.short}\`）`);
    }
    lines.push("");
  }

  const markdown = lines.join("\n") + "\n";
  if (opts.out) {
    writeFileSync(opts.out, markdown);
    console.log(`wrote ${opts.out} (${commits.length} commits, ${[...sections.values()].reduce((n, v) => n + v.length, 0)} listed)`);
  } else {
    process.stdout.write(markdown);
  }
}

main();
