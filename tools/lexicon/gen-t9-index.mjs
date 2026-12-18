#!/usr/bin/env node
/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * Regenerates app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt from the lexicon TSVs
 * that already ship with the app. The index key is the nine-key digit sequence of the pinyin
 * *initials* (可不可以 -> ke bu ke yi -> k b k y -> 5259), which is exactly what the nine-key
 * keyboard looks up while the user types.
 *
 * Curated entries stay first; generated words are appended per key up to MAX_WORDS_PER_KEY so a
 * key that already has enough choices is not padded with noise. Run from the repository root:
 *
 *   node tools/lexicon/gen-t9-index.mjs
 */

import fs from 'node:fs'
import path from 'node:path'

const ROOT = process.cwd()
const ASSET = path.join(ROOT, 'app/src/main/assets/usr/share/fcitx5/pinyin/t9-index.txt')
const MAX_WORDS_PER_KEY = 24
const MAX_KEY_LENGTH = 96

const DIGITS = {
  a: '2', b: '2', c: '2',
  d: '3', e: '3', f: '3',
  g: '4', h: '4', i: '4',
  j: '5', k: '5', l: '5',
  m: '6', n: '6', o: '6',
  p: '7', q: '7', r: '7', s: '7',
  t: '8', u: '8', v: '8',
  w: '9', x: '9', y: '9', z: '9',
}

const SOURCES = [
  // Curated everyday phrases first: they are the ones users expect from kbky-style shorthands.
  { file: 'app/src/main/assets/dictionaries/daily-vocabulary.tsv', word: 0, pinyin: 1 },
  { file: 'app/src/main/assets/dictionaries/personal-vocabulary.tsv', word: 0, pinyin: 1 },
  // hotwords has a leading '#' comment line and space-separated syllables.
  { file: 'app/src/main/assets/dictionaries/hotwords.tsv', word: 1, pinyin: 2, skipHash: true },
  // Game vocabulary is niche but cheap: it adds keys that no general dictionary covers.
  { file: 'data/lexicon/games/entries.tsv', word: 1, pinyin: 2, skipHeader: true },
]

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

const curated = new Map()
const order = []
if (fs.existsSync(ASSET)) {
  for (const line of fs.readFileSync(ASSET, 'utf8').split(/\r?\n/)) {
    const trimmed = line.trim()
    if (!trimmed || trimmed.startsWith('#')) continue
    const eq = trimmed.indexOf('=')
    if (eq <= 0) continue
    const key = trimmed.slice(0, eq)
    const words = trimmed.slice(eq + 1).split('|').map((w) => w.trim()).filter(Boolean)
    if (!/^[2-9]+$/.test(key) || words.length === 0) continue
    if (!curated.has(key)) order.push(key)
    const list = curated.get(key) ?? []
    for (const word of words) if (!list.includes(word)) list.push(word)
    curated.set(key, list)
  }
}

const generated = new Map()
let rows = 0
let accepted = 0
for (const source of SOURCES) {
  const file = path.join(ROOT, source.file)
  if (!fs.existsSync(file)) {
    console.warn(`skip missing ${source.file}`)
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

const merged = new Map(curated)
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

const out = []
for (const key of order) {
  const words = merged.get(key)
  if (!words || words.length === 0) continue
  out.push(`${key}=${words.join('|')}`)
}
fs.writeFileSync(ASSET, out.join('\n') + '\n')

const keys = out.length
const words = out.reduce((sum, line) => sum + line.slice(line.indexOf('=') + 1).split('|').length, 0)
console.log(`read ${rows} rows, accepted ${accepted}, added ${added} words, keys ${keys}, words ${words}`)
console.log(`wrote ${ASSET} (${fs.statSync(ASSET).size} bytes)`)
