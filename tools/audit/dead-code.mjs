#!/usr/bin/env node
/**
 * Dead-code audit (S7, 2026-11-24).
 *
 * Read-only scan of app/src/main/java and app/src/test:
 *   - private top-level/member fun/val/class/object with no reference outside
 *     their declaration (identifier-level grep, comments/strings stripped);
 *   - @Deprecated declarations with no call site;
 *   - TODO comments that already survived the previous two release tags.
 *
 * Writes docs/development-v058/CLEANUP-20261124.md and prints a summary.
 * This script only reports; it never deletes code.
 *
 * Use --check-api for the read-only CI gate in the current checkout.
 */
import fs from "node:fs";
import path from "node:path";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "..");
const SRC_DIRS = ["app/src/main/java", "app/src/test"];
const OUT = path.join(ROOT, "docs/development-v058/CLEANUP-20261124.md");

function walk(dir, acc = [], filePattern = /\.(kt|java)$/) {
  if (!fs.existsSync(dir)) return acc;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory() && entry.name !== "build" && !entry.name.startsWith(".")) {
      walk(full, acc, filePattern);
    } else if (entry.isFile() && filePattern.test(entry.name)) {
      acc.push(full);
    }
  }
  return acc;
}

function blockCommentEnd(text, start) {
  let depth = 1;
  let index = start + 2;
  while (index < text.length && depth > 0) {
    const pair = text.slice(index, index + 2);
    if (pair === "/*") depth++;
    if (pair === "*/") depth--;
    index += pair === "/*" || pair === "*/" ? 2 : 1;
  }
  return index;
}

/** Replace comments and string/char literals with spaces, keeping newlines. */
function stripNonCode(text) {
  let out = "";
  let i = 0;
  while (i < text.length) {
    const c = text[i];
    if (c === "/" && text[i + 1] === "/") {
      while (i < text.length && text[i] !== "\n") { out += " "; i++; }
      continue;
    }
    if (c === "/" && text[i + 1] === "*") {
      const end = blockCommentEnd(text, i);
      out += text.slice(i, end).replace(/[^\n]/g, " ");
      i = end;
      continue;
    }
    if (c === '"') {
      if (text.slice(i, i + 3) === '"""') {
        out += "   "; i += 3;
        while (i < text.length && text.slice(i, i + 3) !== '"""') {
          out += text[i] === "\n" ? "\n" : " "; i++;
        }
        if (i < text.length) { out += "   "; i += 3; }
        continue;
      }
      out += " "; i++;
      while (i < text.length) {
        const d = text[i];
        if (d === "\\") { out += "  "; i += 2; continue; }
        out += d === "\n" ? "\n" : " "; i++;
        if (d === '"') break;
      }
      continue;
    }
    if (c === "'") {
      out += " "; i++;
      while (i < text.length) {
        const d = text[i];
        if (d === "\\") { out += "  "; i += 2; continue; }
        out += d === "\n" ? "\n" : " "; i++;
        if (d === "'") break;
      }
      continue;
    }
    out += c; i++;
  }
  return out;
}


/** Remove comments only, keeping string literals (so "$VAL" references still count). */
function stripComments(text) {
  let out = "";
  let i = 0;
  while (i < text.length) {
    const c = text[i];
    if (c === "/" && text[i + 1] === "/") {
      while (i < text.length && text[i] !== "\n") { out += " "; i++; }
      continue;
    }
    if (c === "/" && text[i + 1] === "*") {
      const end = blockCommentEnd(text, i);
      out += text.slice(i, end).replace(/[^\n]/g, " ");
      i = end;
      continue;
    }
    if (c === '"') {
      if (text.slice(i, i + 3) === '"""') {
        out += '"""'; i += 3;
        while (i < text.length && text.slice(i, i + 3) !== '"""') {
          if (text[i] === "\\") { out += text.slice(i, i + 2); i += 2; continue; }
          out += text[i]; i++;
        }
        if (i < text.length) { out += '"""'; i += 3; }
        continue;
      }
      out += '"'; i++;
      while (i < text.length) {
        const d = text[i];
        if (d === "\\") { out += text.slice(i, i + 2); i += 2; continue; }
        out += d; i++;
        if (d === '"') break;
      }
      continue;
    }
    out += c; i++;
  }
  return out;
}

function lineOf(text, index) {
  let n = 1;
  for (let i = 0; i < index && i < text.length; i++) if (text[i] === "\n") n++;
  return n;
}

function checkApi(root) {
  const referenceRoots = ["app/src", "codegen/src", "lib/common/src", "lib/plugin-base/src", "plugin"];
  const referenceTypes = /\.(kt|java|c|cc|cpp|h|hpp|xml|aidl|pro|json|properties|lua)$/;
  const referenceFiles = referenceRoots.flatMap(dir => walk(path.join(root, dir), [], referenceTypes));
  const keepRules = path.join(root, "app/proguard-rules.pro");
  if (fs.existsSync(keepRules)) referenceFiles.push(keepRules);
  const sourceRoot = path.join(root, "app/src/main/java");
  if (!fs.existsSync(sourceRoot)) {
    console.error("unused-api: missing app/src/main/java");
    return 2;
  }
  const candidates = [];
  const counts = new Map();
  // Kotlin declarations with an ordinary identifier. Dispatch-related modifiers such
  // as override, operator and external are deliberately outside this lexical check.
  const declaration = /^([ \t]*)(?:(private|internal|public|protected)[ \t]+)?(?:(?:suspend|inline|tailrec|const|lateinit|data|sealed|open|abstract|enum|value|annotation)[ \t]+)*(fun|val|var|class|object|interface|typealias)[ \t]+([A-Za-z_]\w*)[ \t]*(?=[(:={<\r]|$)/gm;
  for (const file of walk(sourceRoot, [], /\.kt$/)) {
    const code = stripNonCode(fs.readFileSync(file, "utf8"));
    const relative = path.relative(root, file).split(path.sep).join("/");
    for (const match of code.matchAll(declaration)) {
      const [, indent, visibility, kind, name] = match;
      if (indent && !visibility) continue;
      candidates.push({ file: relative, line: lineOf(code, match.index), kind, name });
      counts.set(name, 0);
    }
  }
  for (const file of referenceFiles) {
    const raw = fs.readFileSync(file, "utf8");
    const source = file.endsWith(".xml") ? raw.replace(/<!--[\s\S]*?-->/g, "") : stripComments(raw);
    for (const name of source.match(/[A-Za-z_]\w*/g) ?? []) {
      if (counts.has(name)) counts.set(name, counts.get(name) + 1);
      // JNI exports encode package and method names with underscores.
      if (name.startsWith("Java_")) {
        const resolved = name.split("__", 1)[0].slice(5).replaceAll("_1", "$").split("_").at(-1).replaceAll("$", "_");
        if (counts.has(resolved)) counts.set(resolved, counts.get(resolved) + 1);
      }
    }
  }
  const baseline = "tools/verify/unused-api-baseline.txt";
  const baselinePath = path.join(root, baseline);
  const readEntries = content => new Set(content.split(/\r?\n/).filter(line => line.trim() && !line.startsWith("#")));
  const allowed = readEntries(fs.existsSync(baselinePath) ? fs.readFileSync(baselinePath, "utf8") : "");
  let failures = 0;
  const base = process.env.SOURCE_CONVENTIONS_BASE;
  if (base) {
    const gitAtRoot = args => execFileSync("git", args, { cwd: root, encoding: "utf8" });
    if (gitAtRoot(["ls-tree", "--name-only", base, "--", baseline]).trim()) {
      const previous = readEntries(gitAtRoot(["show", `${base}:${baseline}`]));
      for (const entry of allowed) {
        if (previous.has(entry)) continue;
        console.log(`ERROR [unused-api] ${baseline}: new baseline entry: ${entry}`);
        failures++;
      }
    }
  }
  for (const item of candidates) {
    const { file, line, kind, name } = item;
    if (counts.get(name) !== 1 || allowed.has(`${file}\t${kind}\t${name}`)) continue;
    console.log(`ERROR [unused-api] ${file}:${line} ${kind} ${name}`);
    failures++;
  }
  console.log(`unused-api: ${failures} unreferenced declaration(s) outside the baseline`);
  return failures > 0 ? 1 : 0;
}

if (process.argv.includes("--check-api")) process.exit(checkApi(process.cwd()));

function git(args, fallback = "") {
  try {
    return execFileSync("git", args, { cwd: ROOT, encoding: "utf8", maxBuffer: 128 * 1024 * 1024 }).trim();
  } catch { return fallback; }
}

const files = [];
for (const rel of SRC_DIRS) {
  for (const full of walk(path.join(ROOT, rel))) {
    const raw = fs.readFileSync(full, "utf8");
    const relPath = path.relative(ROOT, full).split(path.sep).join("/");
    files.push({ full, rel: relPath, raw, code: stripComments(raw), size: fs.statSync(full).size });
  }
}

const tokenCount = new Map();
for (const f of files) {
  for (const token of f.code.match(/[A-Za-z_][A-Za-z0-9_]*/g) || []) {
    tokenCount.set(token, (tokenCount.get(token) || 0) + 1);
  }
}

const declPatterns = [
  ["fun", /^[ \t]*private[ \t]+(?:suspend[ \t]+|inline[ \t]+|operator[ \t]+|open[ \t]+|abstract[ \t]+|tailrec[ \t]+|external[ \t]+)*fun[ \t]+(?:<[^>\n]+>[ \t]*)?([A-Za-z_]\w*)/gm],
  ["val", /^[ \t]*private[ \t]+(?:const[ \t]+|lateinit[ \t]+|companion[ \t]+object[ \t]+)*val[ \t]+([A-Za-z_]\w*)/gm],
  ["class", /^[ \t]*private[ \t]+(?:data[ \t]+|sealed[ \t]+|abstract[ \t]+|open[ \t]+|inner[ \t]+|enum[ \t]+|value[ \t]+)*class[ \t]+([A-Za-z_]\w*)/gm],
  ["object", /^[ \t]*private[ \t]+object[ \t]+([A-Za-z_]\w*)/gm],
];

const seen = new Set();
const dead = [];
const deadByFile = new Map();
for (const f of files) {
  for (const [kind, re] of declPatterns) {
    re.lastIndex = 0;
    let m;
    while ((m = re.exec(f.raw))) {
      const name = m[1];
      const line = lineOf(f.raw, m.index);
      const key = `${f.rel}:${line}:${name}`;
      if (seen.has(key)) continue;
      seen.add(key);
      if ((tokenCount.get(name) || 0) !== 1) continue;
      const item = { file: f.rel, line, kind, name, size: f.size, evidence: "声明处之外 0 次词边界引用（注释/字符串已剔除）" };
      dead.push(item);
      deadByFile.set(f.rel, (deadByFile.get(f.rel) || 0) + 1);
    }
  }
}
dead.sort((a, b) => a.file.localeCompare(b.file) || a.line - b.line);

const deprecated = [];
const depLineRe = /@Deprecated\b/;
for (const f of files) {
  const lines = f.raw.split("\n");
  for (let i = 0; i < lines.length; i++) {
    if (!depLineRe.test(lines[i])) continue;
    let name = null, kind = null, line = i + 1;
    for (let j = i + 1; j < Math.min(lines.length, i + 9); j++) {
      const m = lines[j].match(/^\s*(?:public|internal|private|protected)?\s*(?:suspend|inline|open|override|abstract|data|sealed|enum|value|companion\s+object\s+)?(fun|val|var|class|object|interface)\s+([A-Za-z_]\w*)/);
      if (m) { kind = m[1]; name = m[2]; line = j + 1; break; }
    }
    if (!name) continue;
    if ((tokenCount.get(name) || 0) > 1) continue;
    deprecated.push({ file: f.rel, line, kind, name, size: f.size, evidence: "除声明外 0 次引用" });
  }
}

const todoLineRe = /\bTODO\b/;
const todoFiles = new Map();
for (const f of files) {
  const lines = f.raw.split("\n");
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (!todoLineRe.test(line)) continue;
    if (!/(\/\/|\/\*|\*)/.test(line)) continue;
    if (!todoFiles.has(f.rel)) todoFiles.set(f.rel, []);
    todoFiles.get(f.rel).push({ line: i + 1, text: line.trim().slice(0, 160) });
  }
}

const tags = git(["tag", "--list", "--sort=-creatordate"]).split("\n").filter(Boolean).slice(0, 2);
const tagTimes = tags.map(t => Number(git(["log", "-1", "--format=%ct", t], "0")) || 0);
const threshold = tagTimes.length >= 2 ? tagTimes[1] : Math.floor(Date.now() / 1000) - 30 * 86400;
const thresholdLabel = tagTimes.length >= 2 ? `${tags[1]} (${new Date(threshold * 1000).toISOString().slice(0, 10)})` : "30 天前";

const todos = [];
for (const [rel, entries] of todoFiles) {
  const f = files.find(x => x.rel === rel);
  let blame = "";
  try {
    blame = execFileSync("git", ["blame", "--line-porcelain", "--", rel], { cwd: ROOT, encoding: "utf8", maxBuffer: 128 * 1024 * 1024 });
  } catch { continue; }
  const blameByLine = new Map();
  let current = null;
  for (const bl of blame.split("\n")) {
    const head = bl.match(/^([0-9a-f]{40}) \d+ (\d+)/);
    if (head) { current = { sha: head[1], line: Number(head[2]), time: 0 }; continue; }
    if (!current) continue;
    const tm = bl.match(/^committer-time (\d+)/);
    if (tm) { current.time = Number(tm[1]); continue; }
    if (bl.startsWith("\t")) { blameByLine.set(current.line, { sha: current.sha, time: current.time }); current = null; }
  }
  for (const e of entries) {
    const b = blameByLine.get(e.line);
    if (!b || b.time > threshold) continue;
    todos.push({ file: rel, line: e.line, kind: "TODO", name: e.text, size: f.size,
      evidence: `blame ${b.sha.slice(0, 7)} ${new Date(b.time * 1000).toISOString().slice(0, 10)} 早于 ${thresholdLabel}` });
  }
}

const head = git(["rev-parse", "--short", "HEAD"]);
const today = new Date().toISOString().slice(0, 10);
const rows = (items, kindLabel) => items.length === 0
  ? "| _（无）_ | | | | |\n"
  : items.map(x => `| \`${x.file}:${x.line}\` | ${x.kind} | \`${x.name}\` | ${x.size} | ${x.evidence} |`).join("\n") + "\n";

const doc = `# CLEANUP-${today.replaceAll("-", "")} · 死代码待删清单

- 基线：\`${head}\`
- 日期：${today}
- 方式：\`tools/audit/dead-code.mjs\` 扫描 \`app/src/main/java\` + \`app/src/test\`；剔除注释后按标识符词边界计数（保留字符串内 $变量 引用），声明处计数为 1 视为「疑死」；TODO 用 \`git blame\` 对照最近两个 release tag。
- 结论强度：标识符级静态扫描；反射、\`Class.forName\`、服务端下发名称、Compose/生成代码不在覆盖内。**本轮只报不删**，删除前需整批编译 + 冒烟。

## 摘要

| 类别 | 条目数 | 说明 |
|---|---:|---|
| 私有且无引用 | ${dead.length} | 跨文件词边界命中 1（仅声明） |
| @Deprecated 无调用 | ${deprecated.length} | 声明外 0 次引用 |
| 连续两版未变的 TODO | ${todos.length} | 早于 ${thresholdLabel} |
| **合计** | **${dead.length + deprecated.length + todos.length}** | 待评估 |

## 1. 私有且无引用（fun / val / class / object）

| 文件:行 | 类型 | 符号 | 文件体积(B) | 依据 |
|---|---|---|---:|---|
${rows(dead)}

## 2. @Deprecated 且无调用点

| 文件:行 | 类型 | 符号 | 文件体积(B) | 依据 |
|---|---|---|---:|---|
${rows(deprecated)}

## 3. 连续两版未变的 TODO

| 文件:行 | 类型 | 内容 | 文件体积(B) | 依据 |
|---|---|---|---:|---|
${todos.length === 0 ? "| _（无）_ | | | | |\n" : todos.map(x => `| \`${x.file}:${x.line}\` | TODO | ${x.name.replaceAll("|", "\\|")} | ${x.size} | ${x.evidence} |`).join("\n") + "\n"}
## 附：扫描边界

- 源码根：${SRC_DIRS.map(d => `\`${d}\``).join("、")}；命中文件 ${files.length} 个。
- 已剔除：行注释、块注释、字符串/字符字面量（保留换行以维持行号）。
- 不覆盖：反射、动态代理、XML/JSON 配置里的类名、生成代码（ViewBinding/Hilt 等）。
- 复跑：\`node tools/audit/dead-code.mjs\`（只写本文件，不改源码）。
`;

fs.mkdirSync(path.dirname(OUT), { recursive: true });
fs.writeFileSync(OUT, doc, "utf8");
console.log(`dead-code: scanned ${files.length} files`);
console.log(`dead-code: private-unused=${dead.length} deprecated-unused=${deprecated.length} todo-stale=${todos.length} total=${dead.length + deprecated.length + todos.length}`);
console.log(`dead-code: report ${path.relative(ROOT, OUT)}`);
for (const item of [...dead, ...deprecated, ...todos].slice(0, 10)) {
  console.log(`  ${item.file}:${item.line}  ${item.kind}  ${item.name}`);
}
