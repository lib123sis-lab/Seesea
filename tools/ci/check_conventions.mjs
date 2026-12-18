#!/usr/bin/env node
// SPDX-License-Identifier: LGPL-2.1-or-later
// Lightweight convention checks that do not need the Android toolchain.
// Usage: node tools/ci/check_conventions.mjs [--json] [--line-budget-only]
// Exit code 1 when a blocking rule fails.

import { execFileSync } from 'node:child_process'
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative } from 'node:path'

const root = process.cwd()
const srcRoot = join(root, 'app', 'src', 'main', 'java')
const results = []
const lineBudgetOnly = process.argv.includes('--line-budget-only')
const budgetFile = 'tools/verify/line-budget-allow.txt'
const lineLimit = 800

function walk(dir, out = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) walk(full, out)
    else if (entry.name.endsWith('.kt') || entry.name.endsWith('.java')) out.push(full)
  }
  return out
}

const files = walk(srcRoot)

function lineCount(text) {
  if (!text) return 0
  return text.split('\n').length - Number(text.endsWith('\n'))
}

function parseCaps(contents) {
  const caps = new Map()
  for (const line of contents.split(/\r?\n/)) {
    if (!line.trim() || line.trimStart().startsWith('#')) continue
    const match = /^(\d+)\t(app\/src\/main\/java\/[^\t]+\.(?:kt|java))$/.exec(line)
    if (!match || Number(match[1]) <= lineLimit || caps.has(match[2])) {
      results.push({ rule: 'line-budget', level: 'error', file: budgetFile, detail: `Invalid cap entry: ${line}` })
      continue
    }
    caps.set(match[2], Number(match[1]))
  }
  return caps
}

function fromBase(base, file) {
  const entries = execFileSync('git', ['ls-tree', '-r', '--name-only', base, '--', file], { encoding: 'utf8' })
  if (!entries.trim()) return ''
  return execFileSync('git', ['show', `${base}:${file}`], { encoding: 'utf8' })
}

const caps = parseCaps(existsSync(budgetFile) ? readFileSync(budgetFile, 'utf8') : '')
const base = process.env.SOURCE_CONVENTIONS_BASE
// The first roll-out can migrate the original path-only list. Once present on the base
// branch, a cap cannot be added or raised to bypass a pull request's line budget.
const baseContents = base ? fromBase(base, budgetFile) : ''
const baseCaps = /^# format: line-budget-v1\r?$/m.test(baseContents) ? parseCaps(baseContents) : null

// Rule 1: no debug-only markers left in shipping code.
for (const file of lineBudgetOnly ? [] : files) {
  const text = readFileSync(file, 'utf8')
  const rel = relative(root, file)
  if (text.includes('NKDEBUG')) {
    results.push({ rule: 'no-debug-marker', level: 'error', file: rel, detail: 'NKDEBUG logging must be removed' })
  }
  if (/Log\.e\(\s*"NKDEBUG"/.test(text)) {
    results.push({ rule: 'no-debug-marker', level: 'error', file: rel, detail: 'Log.e("NKDEBUG") must be removed' })
  }
}

// Rule 2: keep individual source files reviewable (allow a small number of known exceptions).
const fileSizeLimit = 900 * 1024
for (const file of files) {
  const rel = relative(root, file).replaceAll('\\', '/')
  const bytes = statSync(file).size
  const lines = lineCount(readFileSync(file, 'utf8'))
  let cap = caps.get(rel) ?? lineLimit
  if (cap > lineLimit && baseCaps) {
    cap = Math.min(cap, baseCaps.get(rel) ?? lineLimit, Math.max(lineLimit, lineCount(fromBase(base, rel))))
  }
  if (lines > cap) {
    results.push({ rule: 'line-budget', level: 'error', file: rel, detail: `${lines} lines exceeds limit of ${cap}` })
  }
  if (!lineBudgetOnly && bytes > fileSizeLimit) {
    results.push({
      rule: 'file-size',
      level: 'warn',
      file: rel,
      detail: `${bytes} bytes exceeds ${fileSizeLimit} bytes`,
    })
  }
}

// Rule 3: avoid blocking disk writes on the input path by preference, reported as a warning.
for (const file of lineBudgetOnly ? [] : files) {
  const rel = relative(root, file)
  const text = readFileSync(file, 'utf8')
  if (/\.writeText\(/.test(text) && !rel.includes('tools/') && !rel.includes('androidTest')) {
    results.push({ rule: 'atomic-write', level: 'warn', file: rel, detail: 'File.writeText found; prefer AtomicFiles' })
  }
}

if (!lineBudgetOnly) {
  const contract = 'tools/verify/critical-tests.txt'
  const entries = existsSync(contract)
    ? readFileSync(contract, 'utf8').split(/\r?\n/).filter(line => line.trim() && !line.trimStart().startsWith('#'))
    : []
  if (!entries.length) {
    results.push({ rule: 'critical-test', level: 'error', file: contract, detail: 'Missing critical source to test mappings' })
  }
  for (const entry of entries) {
    const match = /^(app\/src\/main\/java\/[\w/$]+\.kt)\t(app\/src\/(?:test|androidTest)\/java\/[\w/$]+\.kt)$/.exec(entry)
    if (!match) {
      results.push({ rule: 'critical-test', level: 'error', file: contract, detail: `Invalid test mapping: ${entry}` })
      continue
    }
    const [, source, suite] = match
    const code = existsSync(suite) ? readFileSync(suite, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '') : ''
    if (!existsSync(source) || !/^\s*@(?:org\.junit\.)?Test\b/m.test(code)) {
      results.push({ rule: 'critical-test', level: 'error', file: source, detail: `Expected source and JUnit test at ${suite}` })
    }
  }
}

const json = process.argv.includes('--json')
const errors = results.filter(r => r.level === 'error')
const warnings = results.filter(r => r.level === 'warn')
if (json) {
  console.log(JSON.stringify({ errors: errors.length, warnings: warnings.length, results }, null, 2))
} else {
  for (const r of results) console.log(`${r.level.toUpperCase()} [${r.rule}] ${r.file}: ${r.detail}`)
  console.log(`\n${errors.length} error(s), ${warnings.length} warning(s)`)
}
process.exit(errors.length > 0 ? 1 : 0)
