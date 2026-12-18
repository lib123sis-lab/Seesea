#!/usr/bin/env node
// Push local files to a GitHub branch through the Git Data API.
//
// Why this exists: the build sandbox has no git credentials; `gh api` is the
// only writable channel. A commit created by the API has a different SHA than
// a local commit with identical content, because the API sets committer
// identity/time server-side (see docs/development-v058/ninekey-toolchain-20261122.md).
//
// Usage:
//   node tools/push-api.mjs --title "docs(ninekey): add audit" \
//     --file docs/development-v058/deadcode-audit-20261121.md \
//     --branch fix/v058-user-feedback-20261015 [--message "body"] [--dry-run]
//
// Options:
//   --repo <owner/name>     default: parsed from `git remote get-url origin`
//   --branch <name>         default: current branch
//   --title <text>          commit subject (required)
//   --message <text>        optional commit body
//   --file <path[:remote]>  repeatable; local path may be absolute; remote path
//                           defaults to the path relative to the repo root
//   --base <branch>         only when --branch does not exist yet: parent branch
//   --allow-create          create the branch if missing (requires --base)
//   --dry-run               print the plan, do not write
//   --json                  machine-readable result
//
// Exit codes: 0 ok, 2 usage, 3 auth, 4 conflict, 5 API error.

import { execFileSync } from "node:child_process";
import { readFileSync, statSync } from "node:fs";
import { dirname, relative, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";

const API = process.env.GITHUB_API_URL || "https://api.github.com";
const REPO_ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");

function die(code, message) {
  console.error(`error: ${message}`);
  process.exit(code);
}

function git(args, cwd = REPO_ROOT) {
  return execFileSync("git", args, { cwd, encoding: "utf8" }).trim();
}

function parseArgs(argv) {
  const out = { files: [], dryRun: false, json: false, allowCreate: false };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    const next = () => {
      const value = argv[++i];
      if (value === undefined) die(2, `missing value for ${arg}`);
      return value;
    };
    switch (arg) {
      case "--repo": out.repo = next(); break;
      case "--branch": out.branch = next(); break;
      case "--base": out.base = next(); break;
      case "--title": out.title = next(); break;
      case "--message": out.message = next(); break;
      case "--file": out.files.push(next()); break;
      case "--allow-create": out.allowCreate = true; break;
      case "--dry-run": out.dryRun = true; break;
      case "--json": out.json = true; break;
      case "-h": case "--help":
        console.log(readFileSync(fileURLToPath(import.meta.url), "utf8").split("\n").slice(0, 34).join("\n"));
        process.exit(0);
      default: die(2, `unknown argument: ${arg}`);
    }
  }
  return out;
}

function repoFromRemote() {
  let url = "";
  try { url = git(["remote", "get-url", "origin"]); } catch { /* no remote */ }
  const match = url.match(/github\.com[:/]([^/]+)\/([^/.]+)(?:\.git)?$/);
  if (!match) die(2, "cannot infer --repo from git remote; pass --repo owner/name");
  return `${match[1]}/${match[2]}`;
}

function token() {
  if (process.env.GITHUB_TOKEN) return process.env.GITHUB_TOKEN;
  try {
    const value = execFileSync("gh", ["auth", "token"], { encoding: "utf8" }).trim();
    if (value) return value;
  } catch { /* fall through */ }
  die(3, "no GitHub token: set GITHUB_TOKEN or run `gh auth login`");
}

async function api(method, path, body, auth) {
  const response = await fetch(`${API}${path}`, {
    method,
    headers: {
      accept: "application/vnd.github+json",
      authorization: `Bearer ${auth}`,
      "x-github-api-version": "2022-11-28",
      "user-agent": "penguin-push-api",
      ...(body ? { "content-type": "application/json" } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = { raw: text }; }
  return { status: response.status, ok: response.ok, data };
}

function remotePathFor(spec) {
  const sepIndex = spec.lastIndexOf(":");
  let local = spec;
  let remote = "";
  // Windows drive letters ("C:\...") are not path separators for this syntax.
  if (sepIndex > 1 && !/[A-Za-z]:$/.test(spec.slice(0, sepIndex))) {
    local = spec.slice(0, sepIndex);
    remote = spec.slice(sepIndex + 1);
  }
  const absolute = resolve(REPO_ROOT, local);
  let stat;
  try { stat = statSync(absolute); } catch { die(2, `file not found: ${local}`); }
  if (!stat.isFile()) die(2, `not a regular file: ${local}`);
  const rel = remote || relative(REPO_ROOT, absolute).split(sep).join("/");
  if (rel.startsWith("../")) die(2, `file is outside the repo root: ${local}`);
  return { absolute, remote: rel };
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  if (!opts.title) die(2, "--title is required");
  if (!opts.files.length) die(2, "at least one --file is required");

  const repo = opts.repo || repoFromRemote();
  const branch = opts.branch || git(["rev-parse", "--abbrev-ref", "HEAD"]);
  if (branch === "HEAD") die(2, "detached HEAD; pass --branch");
  const auth = token();
  const files = opts.files.map(remotePathFor);

  // 1. Resolve the remote parent so existing history is preserved.
  let parentSha = null;
  let parentTree = null;
  const head = await api("GET", `/repos/${repo}/git/ref/heads/${encodeURIComponent(branch)}`, null, auth);
  if (head.ok) {
    parentSha = head.data.object.sha;
    const commit = await api("GET", `/repos/${repo}/git/commits/${parentSha}`, null, auth);
    if (!commit.ok) die(5, `cannot read parent commit: ${commit.status} ${JSON.stringify(commit.data)}`);
    parentTree = commit.data.tree.sha;
  } else if (head.status !== 404) {
    die(5, `cannot read ref ${branch}: ${head.status} ${JSON.stringify(head.data)}`);
  } else {
    if (!opts.base) die(2, `branch ${branch} does not exist; pass --base <branch>`);
    const base = await api("GET", `/repos/${repo}/git/ref/heads/${encodeURIComponent(opts.base)}`, null, auth);
    if (!base.ok) die(5, `cannot read base branch ${opts.base}: ${base.status}`);
    parentSha = base.data.object.sha;
    const commit = await api("GET", `/repos/${repo}/git/commits/${parentSha}`, null, auth);
    parentTree = commit.data.tree.sha;
  }

  const plan = { repo, branch, parent: parentSha, create: head.status === 404, files: files.map((f) => f.remote) };
  if (opts.dryRun) {
    console.log(JSON.stringify(plan, null, 2));
    console.log("dry-run: no commit created");
    return;
  }

  // 2. Upload blobs (base64 keeps line endings byte-identical).
  const entries = [];
  for (const file of files) {
    const content = readFileSync(file.absolute);
    const blob = await api("POST", `/repos/${repo}/git/blobs`, {
      content: content.toString("base64"),
      encoding: "base64",
    }, auth);
    if (!blob.ok) die(5, `blob upload failed for ${file.remote}: ${blob.status} ${JSON.stringify(blob.data)}`);
    entries.push({ path: file.remote, mode: "100644", type: "blob", sha: blob.data.sha });
  }

  // 3. Build the tree on top of the current remote tree (parent preserved).
  const tree = await api("POST", `/repos/${repo}/git/trees`, { base_tree: parentTree, tree: entries }, auth);
  if (!tree.ok) die(5, `tree creation failed: ${tree.status} ${JSON.stringify(tree.data)}`);

  const message = opts.message ? `${opts.title}\n\n${opts.message}` : opts.title;
  const commit = await api("POST", `/repos/${repo}/git/commits`, {
    message,
    tree: tree.data.sha,
    parents: [parentSha],
  }, auth);
  if (!commit.ok) die(5, `commit creation failed: ${commit.status} ${JSON.stringify(commit.data)}`);

  // 4. Advance the ref; a concurrent writer makes the PATCH fail (no force).
  let updated = null;
  for (let attempt = 0; attempt < 3; attempt++) {
    const patch = await api("PATCH", `/repos/${repo}/git/refs/heads/${encodeURIComponent(branch)}`, {
      sha: commit.data.sha,
      force: false,
    }, auth);
    if (patch.ok) { updated = patch.data; break; }
    if (patch.status === 422 || patch.status === 409) {
      await new Promise((r) => setTimeout(r, 400 * (attempt + 1)));
      continue;
    }
    die(5, `ref update failed: ${patch.status} ${JSON.stringify(patch.data)}`);
  }
  if (!updated) die(4, `ref update conflict on ${branch}; re-run after the other writer finishes`);

  const result = {
    repo: resultRepo(repo),
    branch,
    remoteSha: commit.data.sha,
    parent: parentSha,
    created: head.status === 404,
    files: files.map((f) => f.remote),
    url: `https://github.com/${repo}/commit/${commit.data.sha}`,
    note: "API-created commit sha differs from a local commit sha: the API sets committer identity and time server-side; content and parent are preserved.",
  };
  if (opts.json) {
    console.log(JSON.stringify(result, null, 2));
  } else {
    console.log(`pushed ${files.length} file(s) to ${repo}@${branch}`);
    console.log(`remote sha: ${result.remoteSha}`);
    console.log(`parent:    ${result.parent}`);
    console.log(result.url);
    console.log(`note: ${result.note}`);
  }
}

function resultRepo(repo) {
  return repo;
}

main().catch((error) => {
  console.error(`error: ${error?.stack || error}`);
  process.exit(5);
});
