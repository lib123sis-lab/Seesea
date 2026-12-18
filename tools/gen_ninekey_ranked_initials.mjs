#!/usr/bin/env node
// SPDX-License-Identifier: GPL-3.0-or-later
// Exact initials, from bundled t9-full readings joined to the MIT jieba frequency table.
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';
const assets = resolve(dirname(fileURLToPath(import.meta.url)), '../app/src/main/assets');
const lines = name => readFileSync(resolve(assets, name), 'utf8').split(/\r?\n/);
const freq = new Map();
for (const row of lines('ranking/jieba-pos.tsv')) {
  const [word,,value] = row.split('\t');
  if (word && /^\d+$/.test(value ?? '')) freq.set(word, Number(value));
}
const buckets = new Map();
for (const row of lines('usr/share/fcitx5/pinyin/t9-full.txt')) {
  const eq = row.indexOf('=');
  if (eq < 0) continue;
  const fields = row.slice(eq + 1).split('|');
  for (let i = 0; i + 1 < fields.length; i += 2) {
    const word = fields[i], syllables = fields[i + 1].split("'");
    if (!/^[\u4e00-\u9fff]{2,3}$/.test(word) || !freq.has(word) ||
        syllables.length !== word.length || syllables.some(s => !/^[a-z]+$/.test(s))) continue;
    const initials = syllables.map(s => s[0]).join('');
    const bucket = buckets.get(initials) ?? new Map();
    bucket.set(word, freq.get(word));
    buckets.set(initials, bucket);
  }
}
const output = ['# Exact initials; t9-full readings and jieba MIT frequencies; max 32 per group'];
for (const key of [...buckets.keys()].sort()) {
  const words = [...buckets.get(key)].sort((a,b)=>b[1]-a[1] || (a[0]<b[0]?-1:a[0]>b[0]?1:0));
  for (const [word, score] of words.slice(0, 32)) output.push(`${key}\t${word}\t${score}`);
}
const result = output.join('\n') + '\n';
const path = resolve(assets, 'ninekey/initials-ranked.tsv');
if (process.argv.includes('--check')) {
  if (readFileSync(path, 'utf8') !== result) { console.error('initials ranked index is stale'); process.exitCode=1; }
  else console.log(`initials ranked index verified: ${output.length - 1} entries`);
} else { writeFileSync(path, result); console.log(`wrote ${output.length - 1} bounded entries`); }
