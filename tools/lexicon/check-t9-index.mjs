#!/usr/bin/env node
/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * Re-derives app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt from the shipped lexicon
 * TSVs with the exact rules of tools/lexicon/gen-t9-index.mjs, then compares the result with the
 * file on disk. Read-only: it never rewrites the asset.
 *
 *   node tools/lexicon/check-t9-index.mjs
 *   node tools/lexicon/check-t9-index.mjs --json
 *   node tools/lexicon/check-t9-index.mjs --show-all
 *
 * Exit codes: 0 = in sync, 1 = drift/invalid asset, 2 = missing input.
 */

import fs from 'node:fs'
import path from 'node:path'
import crypto from 'node:crypto'
import { fileURLToPath } from 'node:url'

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const ASSET = path.join(ROOT, 'app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt')
const MAX_WORDS_PER_KEY = 24
const MAX_KEY_LENGTH = 96

const DIGITS = {
  a: '2', b: '2', c: '2', d: '3', e: '3', f: '3',
  g: '4', h: '4', i: '4', j: '5', k: '5', l: '5',
  m: '6', n: '6', o: '6', p: '7', q: '7', r: '7', s: '7',
  t: '8', u: '8', v: '8', w: '9', x: '9', y: '9', z: '9',
}

const SOURCES = [
  { file: 'app/src/main/assets/dictionaries/daily-vocabulary.tsv', word: 0, pinyin: 1 },
  { file: 'app/src/main/assets/dictionaries/personal-vocabulary.tsv', word: 0, pinyin: 1 },
  { file: 'app/src/main/assets/dictionaries/hotwords.tsv', word: 1, pinyin: 2, skipHash: true },
  { file: 'data/lexicon/games/entries.tsv', word: 1, pinyin: 2, skipHeader: true },
]

const args = new Set(process.argv.slice(2))
const jsonOut = args.has('--json')
const showAll = args.has('--show-all')

if (args.has('--help') || args.has('-h')) {
  console.log('usage: node tools/lexicon/check-t9-index.mjs [--json] [--show-all]')
  process.exit(0)
}

const isCjk = (s) => /^[\u3400-\u9fff]+$/.test(s)

function digitsOf(pinyin) {
  const syllables = pinyin.trim().toLowerCase().split(/[^a-z]+/).filter(Boolean)
  if (syllables.length < 2) return ''
  let out = ''
  for (const syllable of syllables) {
    const digit = DIGITS[syllable[0]]
    if (!digit) return ''
    out += digit
  }
  return out.length <= MAX_KEY_LENGTH ? out : ''
}

function parseIndexText(text) {
  const map = new Map()
  const versionLine = text.split(/\r?\n/).find((line) => line.startsWith("#t9-index v"))
  if (!versionLine) throw new Error("t9-index.txt is missing the #t9-index vN schema header")
  if (versionLine.trim() !== "#t9-index v2") throw new Error(`unsupported t9-index schema: ${versionLine.trim()}`)
  for (const line of text.split(/\r?\n/)) {
    const trimmed = line.trim()
    if (!trimmed || trimmed.startsWith('#')) continue
    const eq = trimmed.indexOf('=')
    if (eq <= 0) continue
    const key = trimmed.slice(0, eq)
    const words = trimmed.slice(eq + 1).split('|').map((w) => w.trim()).filter(Boolean)
    if (!/^[2-9]+$/.test(key) || words.length === 0) {
      throw new Error(`invalid asset line: ${trimmed.slice(0, 120)}`)
    }
    if (!map.has(key)) map.set(key, [])
    const list = map.get(key)
    for (const word of words) if (!list.includes(word)) list.push(word)
  }
  return map
}

function computeExpected(curated) {
  const order = [...curated.keys()]
  const generated = new Map()
  let rows = 0
  let accepted = 0
  const missingSources = []

  for (const source of SOURCES) {
    const file = path.join(ROOT, source.file)
    if (!fs.existsSync(file)) {
      missingSources.push(source.file)
      continue
    }
    const lines = fs.readFileSync(file, 'utf8').split(/\r?\n/)
    for (const [index, line] of lines.entries()) {
      if (!line.trim()) continue
      if (source.skipHash && line.startsWith('#')) continue
      if (source.skipHeader && index === 0) continue
      const cols = line.split('\t')
      const word = (cols[source.word] ?? '').trim()
      const pinyin = (cols[source.pinyin] ?? '').trim()
      rows++
      if (!word || !pinyin || !isCjk(word)) continue
      const key = digitsOf(pinyin)
      if (!key || key.length < 2) continue
      accepted++
      if (!generated.has(key)) generated.set(key, [])
      const list = generated.get(key)
      if (!list.includes(word) && list.length < MAX_WORDS_PER_KEY) list.push(word)
    }
  }

  const merged = new Map()
  for (const [key, words] of curated) merged.set(key, [...words])

  let added = 0
  for (const [key, words] of [...generated.entries()].sort(([a], [b]) => a.localeCompare(b))) {
    const existing = merged.get(key) ?? []
    const next = [...existing]
    for (const word of words) {
      if (next.includes(word)) continue
      if (next.length >= MAX_WORDS_PER_KEY) break
      next.push(word)
      added++
    }
    if (!order.includes(key)) order.push(key)
    merged.set(key, next)
  }

  const lines = []
  const map = new Map()
  for (const key of order) {
    const words = merged.get(key)
    if (!words || words.length === 0) continue
    if (words.length > MAX_WORDS_PER_KEY) {
      throw new Error(`curated key ${key} has ${words.length} words (> ${MAX_WORDS_PER_KEY})`)
    }
    map.set(key, [...words])
    lines.push(`${key}=${words.join('|')}`)
  }

  return { map, lines, rows, accepted, added, missingSources }
}

function compare(actual, expected) {
  const addedKeys = []
  const removedKeys = []
  const changed = []

  for (const key of expected.keys()) {
    if (!actual.has(key)) {
      addedKeys.push(key)
      continue
    }
    const a = actual.get(key)
    const e = expected.get(key)
    if (a.join('|') !== e.join('|')) {
      changed.push({ key, actual: a, expected: e })
    }
  }
  for (const key of actual.keys()) if (!expected.has(key)) removedKeys.push(key)

  return { addedKeys, removedKeys, changed }
}

function main() {
  if (!fs.existsSync(ASSET)) {
    console.error(`missing ${ASSET}`)
    process.exit(2)
  }

  const text = fs.readFileSync(ASSET, 'utf8')
  let actual
  try {
    actual = parseIndexText(text)
  } catch (error) {
    console.error(`invalid t9-index.txt: ${error.message}`)
    process.exit(1)
  }

  const expected = computeExpected(actual)
  const diff = compare(actual, expected.map)

  const actualWords = [...actual.values()].reduce((sum, words) => sum + words.length, 0)
  const expectedWords = [...expected.map.values()].reduce((sum, words) => sum + words.length, 0)
  const keyCount = actual.size
  const drift = diff.addedKeys.length + diff.removedKeys.length + diff.changed.length

  const report = {
    asset: path.relative(ROOT, ASSET).replaceAll('\\', '/'),
    sha256: crypto.createHash('sha256').update(text).digest('hex'),
    actual: { lines: text.split(/\r?\n/).filter(Boolean).length, keys: keyCount, words: actualWords },
    expected: { keys: expected.map.size, words: expectedWords },
    sourceRows: expected.rows,
    acceptedSourceRows: expected.accepted,
    addedWords: expected.added,
    missingSources: expected.missingSources,
    addedKeys: diff.addedKeys,
    removedKeys: diff.removedKeys,
    changed: diff.changed,
    inSync: drift === 0,
  }

  if (jsonOut) {
    console.log(JSON.stringify(report, null, 2))
  } else {
    console.log(`t9-index.txt: ${report.actual.lines} lines, ${keyCount} keys, ${actualWords} words`)
    console.log(`expected:     ${expected.map.size} keys, ${expectedWords} words ` +
      `(source rows ${expected.rows}, accepted ${expected.accepted}, generated additions ${expected.added})`)
    if (expected.missingSources.length > 0) {
      console.log(`missing sources (generator would skip): ${expected.missingSources.join(', ')}`)
    }
    if (drift === 0) {
      console.log('OK: asset matches a fresh generation')
    } else {
      console.log(`DRIFT: ${diff.addedKeys.length} new keys, ${diff.removedKeys.length} stale keys, ` +
        `${diff.changed.length} changed keys`)
      const limit = showAll ? Infinity : 10
      diff.addedKeys.slice(0, limit).forEach((key) => console.log(`  + ${key}`))
      diff.removedKeys.slice(0, limit).forEach((key) => console.log(`  - ${key}`))
      diff.changed.slice(0, limit).forEach(({ key, actual: a, expected: e }) => {
        const added = e.filter((w) => !a.includes(w))
        const removed = a.filter((w) => !e.includes(w))
        console.log(`  ~ ${key}: +[${added.join('|')}] -[${removed.join('|')}]`)
      })
    }
  }

  process.exit(drift === 0 ? 0 : 1)
}

main()
