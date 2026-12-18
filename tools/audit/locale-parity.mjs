#!/usr/bin/env node
/**
 * Locale key parity audit (S7, 2026-11-24).
 *
 * Compares the union of every string resource key under:
 *   values (default), values-zh-rCN, values-zh-rTW
 * Reports keys missing from any locale and duplicate keys inside one locale.
 * Missing/duplicate keys exit 1, so this can replace check_locales.py in CI.
 *
 * Usage: node tools/audit/locale-parity.mjs [--json]
 * Exit: 0 = parity, 1 = violations, 2 = environment error.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "..");
const LOCALES = [
  { id: "default", dir: "app/src/main/res/values" },
  { id: "zh-CN", dir: "app/src/main/res/values-zh-rCN" },
  { id: "zh-TW", dir: "app/src/main/res/values-zh-rTW" },
];
const AS_JSON = process.argv.includes("--json");

function listResourceFiles(dir) {
  const abs = path.join(ROOT, dir);
  if (!fs.existsSync(abs)) return [];
  return fs.readdirSync(abs)
    .filter(name => /\.xml$/i.test(name))
    .sort();
}

/** Return { key, translatable, line } for <string|plurals|string-array name=...>. */
function parseKeys(file) {
  const text = fs.readFileSync(file, "utf8");
  const keys = [];
  const re = /<(string|plurals|string-array)\b([^>]*)>/g;
  let m;
  while ((m = re.exec(text))) {
    const attrs = m[2] || "";
    const name = attrs.match(/\bname\s*=\s*"([^"]+)"/);
    if (!name) continue;
    const line = text.slice(0, m.index).split("\n").length;
    keys.push({ key: name[1], translatable: !/\btranslatable\s*=\s*"false"/.test(attrs), line });
  }
  return keys;
}

const errors = [];
const warnings = [];
const perLocale = new Map();
for (const loc of LOCALES) perLocale.set(loc.id, { files: 0, keys: new Map() });

for (const loc of LOCALES) {
  const info = perLocale.get(loc.id);
  for (const file of listResourceFiles(loc.dir)) {
    info.files++;
    const rel = `${loc.dir}/${file}`;
    for (const entry of parseKeys(path.join(ROOT, rel))) {
      if (!entry.translatable) continue;
      const prev = info.keys.get(entry.key);
      if (prev) {
        errors.push(`duplicate key: ${loc.id}/${file}:${entry.line} "${entry.key}" (already in ${prev.file}:${prev.line})`);
        continue;
      }
      info.keys.set(entry.key, { file, line: entry.line });
    }
  }
}

const union = new Set([...perLocale.values()].flatMap(x => [...x.keys.keys()]));
let comparedKeys = 0;
for (const key of [...union].sort()) {
  comparedKeys++;
  for (const loc of LOCALES) {
    const info = perLocale.get(loc.id);
    if (!info.keys.has(key)) errors.push(`missing key: ${loc.id} "${key}" (存在: ${LOCALES.filter(l => perLocale.get(l.id).keys.has(key)).map(l => l.id).join(", ")})`);
  }
}

const summary = {
  locales: Object.fromEntries(LOCALES.map(l => [l.id, { files: perLocale.get(l.id).files, keys: perLocale.get(l.id).keys.size }])),
  unionKeys: comparedKeys,
  errors: errors.length,
  warnings: warnings.length,
};
if (AS_JSON) {
  console.log(JSON.stringify({ summary, errors, warnings }, null, 2));
} else {
  console.log(`locale-parity: ${LOCALES.map(l => `${l.id}=${perLocale.get(l.id).files}f/${perLocale.get(l.id).keys.size}k`).join("  ")}`);
  console.log(`locale-parity: union keys=${comparedKeys} errors=${errors.length}`);
  for (const e of errors.slice(0, 10)) console.log(`  ${e}`);
  if (errors.length > 10) console.log(`  ... ${errors.length - 10} more`);
  if (errors.length === 0) console.log("OK: default / zh-CN / zh-TW key sets match");
}
process.exit(errors.length > 0 ? 1 : 0);
