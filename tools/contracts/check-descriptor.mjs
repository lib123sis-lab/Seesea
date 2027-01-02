#!/usr/bin/env node
/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * Verifies app/src/main/assets/descriptor.json against the asset tree:
 *   - every file/dir listed in the descriptor exists with the recorded SHA-256
 *   - no unlisted files/dirs exist (honouring the DataDescriptor excludes)
 *   - the descriptor-level SHA-256 matches the documented algorithm
 *     sha256(files+symlinks sorted by path, joined as "path" + "value" with ", ")
 *
 *   node tools/contracts/check-descriptor.mjs            # full verification
 *   node tools/contracts/check-descriptor.mjs --quick    # pinyin tables + overall only
 *   node tools/contracts/check-descriptor.mjs --json
 *
 * Read-only. Exit codes: 0 = ok, 1 = mismatch, 2 = missing input.
 */

import fs from 'node:fs'
import path from 'node:path'
import crypto from 'node:crypto'
import { fileURLToPath } from 'node:url'

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const ASSETS = path.join(ROOT, 'app/src/main/assets')
const DESCRIPTOR = path.join(ASSETS, 'descriptor.json')

const QUICK_FILES = [
  'usr/share/fcitx5/pinyin/customphrase',
  'usr/share/fcitx5/pinyin/t9-index.txt',
  'usr/share/fcitx5/pinyin/t9-en.txt',
]

// Keep in sync with app/build.gradle.kts `configure<DataDescriptorPluginExtension> { excludes ... }`.
const EXCLUDED_DIRS = ['handwriting', 'keyboards', 'voice', 'theme', 'translation', 'tts', 'ranking', 'fonts']
const EXCLUDED_FILES = new Set([
  'lexicon/full.slx', 'lexicon/readings.tsv', 'lexicon/manifest.json',
  'usr/share/fcitx5/pinyin/t9-full.txt',
  'dictionaries/common-readings.tsv', 'dictionaries/verified-vocabulary.tsv',
  'usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict',
  'usr/share/fcitx5/pinyin/dictionaries/daily-cn.dict',
  'usr/share/fcitx5/pinyin/dictionaries/personal-cn.dict',
  'dictionaries/daily-vocabulary.tsv',
  'dictionaries/personal-vocabulary.tsv',
  'dictionaries/music-vocabulary.tsv',
  'dictionaries/hotwords.tsv',
  'dictionaries/v056-daily-source.txt',
  'dictionaries/v056-additions-source.txt',
  'dictionaries/daily-customphrase',
])

const args = new Set(process.argv.slice(2))
const jsonOut = args.has('--json')
const quick = args.has('--quick')

if (args.has('--help') || args.has('-h')) {
  console.log('usage: node tools/contracts/check-descriptor.mjs [--quick] [--json]')
  process.exit(0)
}

const sha256 = (data) => crypto.createHash('sha256').update(data).digest('hex')

function sha256File(file) {
  return sha256(fs.readFileSync(file))
}

function isExcluded(rel) {
  if (rel === 'descriptor.json') return true
  if (EXCLUDED_FILES.has(rel)) return true
  return EXCLUDED_DIRS.some((dir) => rel === dir || rel.startsWith(`${dir}/`))
}

function comparePaths(a, b) {
  // Java TreeMap/String.compareTo semantics: UTF-16 code unit order, not locale order.
  return a < b ? -1 : a > b ? 1 : 0
}

function sortEntries(map) {
  return [...map.entries()].sort(([a], [b]) => comparePaths(a, b))
}

function walk(dir, base, files, symlinks) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const rel = base ? `${base}/${entry.name}` : entry.name
    if (isExcluded(rel)) continue
    const abs = path.join(dir, entry.name)
    if (entry.isSymbolicLink()) {
      symlinks.set(rel, fs.readlinkSync(abs).replaceAll('\\', '/'))
    } else if (entry.isDirectory()) {
      files.set(rel, '')
      walk(abs, rel, files, symlinks)
    } else if (entry.isFile()) {
      files.set(rel, sha256File(abs))
    }
  }
}

// The Gradle plugin walks only included files, so a directory whose entire content is excluded
// (for example usr/share/fcitx5/pinyin/dictionaries after its three .dict files are ignored) is
// not emitted. Mirror that by pruning directories without any included descendant.
function pruneEmptyDirs(files) {
  let removed = true
  while (removed) {
    removed = false
    for (const [rel, value] of [...files]) {
      if (value !== '') continue
      const prefix = `${rel}/`
      const hasChild = [...files.keys()].some((key) => key.startsWith(prefix))
      if (!hasChild) {
        files.delete(rel)
        removed = true
      }
    }
  }
}

function overallHash(files, symlinks) {
  const merged = new Map([...files, ...symlinks])
  const payload = sortEntries(merged).map(([key, value]) => key + value).join(', ')
  return sha256(Buffer.from(payload, 'utf8'))
}

function validateHashes(files, symlinks) {
  const problems = []
  for (const [key, value] of [...files, ...symlinks]) {
    if (value === '') continue
    if (!/^[0-9a-f]{64}$/.test(value)) problems.push(`bad hash for ${key}: ${value}`)
  }
  return problems
}

function main() {
  if (!fs.existsSync(DESCRIPTOR)) {
    console.error(`missing ${DESCRIPTOR}`)
    process.exit(2)
  }

  let descriptor
  try {
    descriptor = JSON.parse(fs.readFileSync(DESCRIPTOR, 'utf8'))
  } catch (error) {
    console.error(`invalid descriptor.json: ${error.message}`)
    process.exit(2)
  }
  if (!descriptor.files || typeof descriptor.files !== 'object') {
    console.error('descriptor.json must contain a `files` object')
    process.exit(2)
  }

  const recordedFiles = new Map(Object.entries(descriptor.files))
  const recordedSymlinks = new Map(Object.entries(descriptor.symlinks ?? {}))
  const problems = validateHashes(recordedFiles, recordedSymlinks)

  const recordedOverall = descriptor.sha256 ?? ''
  const computedOverall = overallHash(recordedFiles, recordedSymlinks)
  if (recordedOverall !== computedOverall) {
    problems.push(`descriptor sha256 mismatch: recorded ${recordedOverall || '<empty>'}, computed ${computedOverall}`)
  }

  const diskFiles = new Map()
  const diskSymlinks = new Map()
  const missing = []
  const extra = []
  const changed = []

  if (quick) {
    for (const rel of QUICK_FILES) {
      const abs = path.join(ASSETS, rel)
      if (!fs.existsSync(abs)) {
        missing.push(rel)
        continue
      }
      const actual = sha256File(abs)
      const expected = recordedFiles.get(rel)
      if (!expected) missing.push(rel)
      else if (actual !== expected) {
        changed.push({ path: rel, expected, actual })
      }
    }
  } else {
    walk(ASSETS, '', diskFiles, diskSymlinks)
    pruneEmptyDirs(diskFiles)

    for (const [rel, expected] of recordedFiles) {
      if (!diskFiles.has(rel)) {
        missing.push(rel)
        continue
      }
      const actual = diskFiles.get(rel)
      if (actual !== expected) changed.push({ path: rel, expected, actual })
    }
    for (const rel of diskFiles.keys()) {
      if (!recordedFiles.has(rel)) extra.push(rel)
    }
    for (const [rel, expected] of recordedSymlinks) {
      if (!diskSymlinks.has(rel)) missing.push(`${rel} (symlink)`)
      else if (diskSymlinks.get(rel) !== expected) {
        changed.push({ path: `${rel} (symlink)`, expected, actual: diskSymlinks.get(rel) })
      }
    }
    for (const rel of diskSymlinks.keys()) {
      if (!recordedSymlinks.has(rel)) extra.push(`${rel} (symlink)`)
    }
  }

  const fileCount = [...recordedFiles.values()].filter((value) => value !== '').length
  const dirCount = recordedFiles.size - fileCount
  const report = {
    descriptor: path.relative(ROOT, DESCRIPTOR).replaceAll('\\', '/'),
    mode: quick ? 'quick' : 'full',
    entries: recordedFiles.size,
    files: fileCount,
    directories: dirCount,
    symlinks: recordedSymlinks.size,
    overall: recordedOverall,
    missing,
    extra,
    changed,
    problems,
    ok: problems.length === 0 && missing.length === 0 && extra.length === 0 && changed.length === 0,
  }

  if (jsonOut) {
    console.log(JSON.stringify(report, null, 2))
  } else {
    console.log(`descriptor.json: ${recordedFiles.size} entries ` +
      `(${fileCount} files, ${dirCount} dirs), ${recordedSymlinks.size} symlinks, mode=${report.mode}`)
    console.log(`overall sha256: ${recordedOverall}`)
    if (quick) console.log(`quick files: ${QUICK_FILES.join(', ')}`)
    if (report.ok) {
      console.log(`OK: descriptor matches ${quick ? 'quick-checked files' : 'the source asset tree'}`)
    } else {
      const limit = 20
      missing.slice(0, limit).forEach((rel) => console.log(`  - missing: ${rel}`))
      extra.slice(0, limit).forEach((rel) => console.log(`  + extra:   ${rel}`))
      changed.slice(0, limit).forEach((item) => {
        console.log(`  ~ changed: ${item.path}`)
        console.log(`      expected ${item.expected}`)
        console.log(`      actual   ${item.actual}`)
      })
      problems.slice(0, limit).forEach((problem) => console.log(`  ! ${problem}`))
      console.log(`FAILED: ${missing.length} missing, ${extra.length} extra, ` +
        `${changed.length} changed, ${problems.length} problems`)
    }
  }

  process.exit(report.ok ? 0 : 1)
}

main()
