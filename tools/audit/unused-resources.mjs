#!/usr/bin/env node
// SPDX-License-Identifier: LGPL-2.1-or-later
//
// Report-only audit: find resources / assets / native libs that look unreferenced.
// Nothing is deleted or modified. Heuristics intentionally lean conservative:
// dynamic lookups (getIdentifier, asset paths built with string templates) can
// hide references, so the output is a review list, not a verdict.
//
// Usage:
//   node tools/audit/unused-resources.mjs
//   node tools/audit/unused-resources.mjs --limit 50
//   node tools/audit/unused-resources.mjs --json /tmp/unused.json

import { readdirSync, statSync, readFileSync, writeFileSync, existsSync } from 'node:fs'
import { join, relative, basename, extname, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = dirname(fileURLToPath(import.meta.url))
const ROOT = join(HERE, '..', '..')
const APP_MAIN = join(ROOT, 'app', 'src', 'main')
const LIMIT = argValue('--limit', 20)
const JSON_OUT = argValue('--json', null)

function argValue(flag, fallback) {
  const i = process.argv.indexOf(flag)
  return i > 0 && process.argv[i + 1] ? process.argv[i + 1] : fallback
}

function walk(dir, predicate = () => true, out = []) {
  if (!existsSync(dir)) return out
  for (const name of readdirSync(dir)) {
    const p = join(dir, name)
    const st = statSync(p)
    if (st.isDirectory()) walk(p, predicate, out)
    else if (predicate(p)) out.push(p)
  }
  return out
}

const TEXT_EXT = new Set(['.kt', '.java', '.xml', '.pro', '.kts', '.gradle', '.json', '.md', '.txt', '.py', '.mjs', '.js'])
const SOURCE_DIRS = [
  join(ROOT, 'app', 'src', 'main'),
  join(ROOT, 'app', 'src', 'test'),
  join(ROOT, 'app', 'src', 'androidTest'),
  join(ROOT, 'tools', 'ci'),
]
// Build scripts and asset-side configuration also name resources/assets
// (resValue app_icon="@drawable/...", fcitx addon configs, descriptor.json…).
const EXTRA_SOURCES = [
  join(ROOT, 'app', 'build.gradle.kts'),
  join(ROOT, 'build.gradle.kts'),
  join(ROOT, 'gradle', 'libs.versions.toml'),
]

// ---------- corpus ----------
const sourceFiles = SOURCE_DIRS.flatMap((d) => walk(d, (p) => TEXT_EXT.has(extname(p))))
const extraFiles = EXTRA_SOURCES.filter((p) => existsSync(p))
let corpus = [...sourceFiles, ...extraFiles].map((p) => readFileSync(p, 'utf8')).join('\n')

// ---------- Android resources ----------
const resRoot = join(APP_MAIN, 'res')
const declared = new Map() // "type/name" -> file
const VALUE_ELEMENT_TYPE = {
  string: 'string', color: 'color', dimen: 'dimen', style: 'style', bool: 'bool',
  integer: 'integer', 'string-array': 'array', 'integer-array': 'array', array: 'array',
  plurals: 'plurals', attr: 'attr', fraction: 'fraction',
}
for (const dir of existsSync(resRoot) ? readdirSync(resRoot) : []) {
  const dirPath = join(resRoot, dir)
  if (!statSync(dirPath).isDirectory()) continue
  const type = dir.split('-')[0]
  for (const p of walk(dirPath, () => true)) {
    if (type === 'values') {
      const xml = readFileSync(p, 'utf8')
      for (const m of xml.matchAll(/<([a-zA-Z-]+)[^>]*\bname="([^"]+)"/g)) {
        const t = VALUE_ELEMENT_TYPE[m[1]]
        if (t) declared.set(`${t}/${m[2]}`, p)
      }
    } else {
      const file = basename(p)
      const name = file.slice(0, file.length - extname(file).length)
      declared.set(`${type}/${name}`, p)
    }
  }
}

const pascal = (s) => s.replace(/(^|_)([a-z0-9])/g, (_, __, c) => c.toUpperCase()).replace(/_/g, '')
const refsById = new Map()
for (const key of declared.keys()) {
  const [type, name] = key.split('/')
  // Custom view attributes are referenced as app:attrName="…", not @attr/…; skip them.
  if (type === 'attr') { refsById.set(key, true); continue }
  const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  // A dotted XML style name becomes an underscored R.style field in Kotlin and Java.
  const field = type === 'style' ? escaped.replaceAll('\\.', '_') : escaped
  const re = new RegExp(`(?:R\\.${type}\\.${field}\\b|@${type}/${escaped}\\b)`)
  // ViewBinding inflates layouts without a literal R.layout reference.
  const binding = type === 'layout' ? corpus.includes(`${pascal(name)}Binding`) : false
  if (re.test(corpus) || binding) refsById.set(key, true)
}
const dynamicLookups = (corpus.match(/getIdentifier\s*\(/g) || []).length
const unusedRes = [...declared.keys()].filter((k) => !refsById.has(k))

// ---------- assets ----------
const assetsRoot = join(APP_MAIN, 'assets')
const assetFiles = walk(assetsRoot, () => true)
// Files listed in descriptor.json are copied at runtime; treat as referenced.
const descriptorPath = join(assetsRoot, 'descriptor.json')
const descriptor = existsSync(descriptorPath) ? readFileSync(descriptorPath, 'utf8') : ''
// Runtime configuration (fcitx addon .conf, theme indexes, model manifests) names
// assets and native addons dynamically, so include it in the reference corpus.
const configCorpus = walk(assetsRoot, (p) => ['.conf', '.json', '.txt', '.ini'].includes(extname(p)))
  .map((p) => readFileSync(p, 'utf8')).join('\n')
const unusedAssets = []
for (const p of assetFiles) {
  const rel = relative(assetsRoot, p).split('\\').join('/')
  const base = basename(rel)
  const segments = rel.split('/')
  const inDescriptor = descriptor.includes(base)
  // Asset paths are frequently built as "<root>/<character>/<name>.png"; treat any
  // ancestor directory of two or more segments as a reference (theme/ext/v1, …).
  const ancestorReferenced = segments.slice(0, -1).some((_, i) => {
    if (i < 1) return false
    const prefix = segments.slice(0, i + 1).join('/')
    return corpus.includes(`${prefix}/`)
  })
  const inCorpus = corpus.includes(rel) || corpus.includes(base) || ancestorReferenced || configCorpus.includes(base)
  if (!inDescriptor && !inCorpus) unusedAssets.push({ path: rel, bytes: statSync(p).size })
}
unusedAssets.sort((a, b) => b.bytes - a.bytes)

// ---------- native libs ----------
const soFiles = [
  ...walk(join(APP_MAIN, 'jniLibs'), (p) => p.endsWith('.so')),
  ...walk(join(ROOT, 'tools', 'full-voice', 'jniLibs'), (p) => p.endsWith('.so')),
]
const soNames = soFiles.map((p) => basename(p))
const unusedLibs = []
for (const p of soFiles) {
  const name = basename(p) // libfoo.so
  const stem = name.replace(/^lib/, '').replace(/\.so$/, '')
  const loadRe = new RegExp(`System\\.loadLibrary\\s*\\(\\s*"${stem.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}"`)
  const loaded = loadRe.test(corpus)
  // fcitx addons are loaded by name from <addon>.conf, not by System.loadLibrary.
  const configuredAddon = configCorpus.includes(`"${stem}"`) || configCorpus.includes(`=${stem}`) || configCorpus.includes(`${stem}.so`)
  // A dependent .so keeps its DT_NEEDED name as a plain string in .dynstr.
  const neededByOtherSo = soFiles.some((other) => {
    if (other === p) return false
    const buf = readFileSync(other)
    return buf.includes(Buffer.from(name, 'ascii'))
  })
  if (!loaded && !configuredAddon && !neededByOtherSo) unusedLibs.push({ path: relative(ROOT, p).split('\\').join('/'), bytes: statSync(p).size })
}
unusedLibs.sort((a, b) => b.bytes - a.bytes)

// ---------- output ----------
const summary = {
  scanned: { resources: declared.size, assets: assetFiles.length, nativeLibs: soFiles.length },
  unused: { resources: unusedRes.length, assets: unusedAssets.length, nativeLibs: unusedLibs.length },
  dynamicGetIdentifierCalls: dynamicLookups,
  unusedResources: unusedRes.sort(),
  unusedAssets,
  unusedNativeLibs: unusedLibs,
  note: 'Review before deleting: dynamic getIdentifier(), string-concatenated asset paths and runtime downloads are not visible to this scan.',
}

if (JSON_OUT) {
  writeFileSync(JSON_OUT, JSON.stringify(summary, null, 2))
  console.log(`wrote ${JSON_OUT}`)
  process.exit(0)
}

console.log(`scanned: ${declared.size} resources, ${assetFiles.length} assets, ${soFiles.length} native libs`)
console.log(`suspected unused: ${unusedRes.length} resources, ${unusedAssets.length} assets, ${unusedLibs.length} libs`)
console.log(`dynamic getIdentifier() calls in sources: ${dynamicLookups} (may hide resource refs)`)
console.log('')
console.log(`-- resources (first ${LIMIT} of ${unusedRes.length}) --`)
for (const r of unusedRes.slice(0, LIMIT)) console.log(`  ${r}`)
console.log('')
console.log(`-- assets (first ${LIMIT} of ${unusedAssets.length}) --`)
for (const a of unusedAssets.slice(0, LIMIT)) console.log(`  ${(a.bytes / 1024).toFixed(0).padStart(8)} KiB  ${a.path}`)
console.log('')
console.log(`-- native libs (first ${LIMIT} of ${unusedLibs.length}) --`)
for (const l of unusedLibs.slice(0, LIMIT)) console.log(`  ${(l.bytes / 1024).toFixed(0).padStart(8)} KiB  ${l.path}`)
console.log('')
console.log(summary.note)
