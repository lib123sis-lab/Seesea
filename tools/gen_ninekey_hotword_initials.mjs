#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// Build a bounded exact-initial index from the already bundled hotword table.
// Only accept readings that agree character-by-character with the bundled handwriting
// readings and the complete hotword pinyin; ambiguous/unresolved readings are omitted.
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const assets = resolve(root, 'app/src/main/assets');
const read = name => readFileSync(resolve(assets, name), 'utf8').split(/\r?\n/);
const norm = s => s.toLowerCase().replaceAll('ü', 'v').normalize('NFD').replace(/[\u0300-\u036f]/g, '');
const charPinyin = new Map();
for (const row of read('handwriting/pinyin.tsv')) {
  const [ch, py] = row.split('\t');
  if (ch && py) charPinyin.set(ch, norm(py));
}
const digit = Object.fromEntries(['abc','def','ghi','jkl','mno','pqrs','tuv','wxyz']
  .flatMap((letters, i) => [...letters].map(ch => [ch, String(i + 2)])));
const buckets = new Map();
for (const row of read('hotword/merged.tsv')) {
  const [word, pinyin, rawScore] = row.split('\t');
  if (!word || !pinyin || !/^[\u4e00-\u9fff]{2,3}$/.test(word)) continue;
  const readings = [...word].map(ch => charPinyin.get(ch));
  if (readings.some(x => !x) || readings.join('') !== norm(pinyin)) continue;
  const code = readings.map(x => digit[x[0]]).join('');
  const score = Number(rawScore);
  if (code.length !== word.length || !Number.isFinite(score)) continue;
  const values = buckets.get(code) ?? new Map();
  values.set(word, Math.max(values.get(word) ?? -Infinity, score));
  buckets.set(code, values);
}
const rows = ['# exact initials of bundled hotwords; score descending; max 32 per key'];
for (const code of [...buckets.keys()].sort()) {
  const values = [...buckets.get(code)].sort((a,b) => b[1] - a[1] || (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0));
  for (const [word] of values.slice(0, 32)) rows.push(`${code}\t${word}`);
}
const result = rows.join('\n') + '\n';
const dest = resolve(assets, 'ninekey/t9-hotword-initials.tsv');
if (process.argv.includes('--check')) {
  if (readFileSync(dest, 'utf8') !== result) { console.error('hotword initials index is stale'); process.exitCode = 1; }
  else console.log(`hotword initials index verified: ${rows.length - 1} entries`);
} else { writeFileSync(dest, result); console.log(`wrote ${rows.length - 1} bounded entries`); }
