#!/usr/bin/env node
/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * Structural checks for the keyboard layout contract files in tools/contracts/layouts/.
 * These files are the source of truth consumed by LayoutSpecConsistencyTest; this script
 * catches malformed specs before a JVM test run (the build environment may not have a JDK).
 *
 *   node tools/contracts/check-layouts.mjs
 *   node tools/contracts/check-layouts.mjs --json
 *
 * Exit codes: 0 = ok, 1 = problems, 2 = missing input.
 */

import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const DIR = path.join(ROOT, 'tools/contracts/layouts')
const FILES = ['ninekey-sentence.json', 'text.json']
const ACTION_PREFIXES = new Set([
  'FcitxKeyAction',
  'NineKeyAction',
  'SymAction',
  'CapsAction',
  'LayoutSwitchAction',
  'PickerSwitchAction',
  'LangSwitchAction',
  'LangSwitchLongAction',
  'ShowInputMethodPickerAction',
  'ClearAllTextAction',
  'SpaceLongPressAction',
  'SendAction',
])

const args = new Set(process.argv.slice(2))
const jsonOut = args.has('--json')

if (args.has('--help') || args.has('-h')) {
  console.log('usage: node tools/contracts/check-layouts.mjs [--json]')
  process.exit(0)
}

function actionName(value) {
  if (typeof value !== 'string' || value.length === 0) return null
  const colon = value.indexOf(':')
  return colon === -1 ? value : value.slice(0, colon)
}

function checkKey(file, rowIndex, keyIndex, key, problems) {
  const where = `${file} row ${rowIndex} key ${keyIndex}`
  if (key === null || typeof key !== 'object' || Array.isArray(key)) {
    problems.push(`${where}: not an object`)
    return
  }
  if (!Number.isFinite(key.width) || key.width < 0 || key.width > 1) {
    problems.push(`${where}: width must be within [0, 1], got ${key.width}`)
  }
  if (typeof key.press !== 'string' || !ACTION_PREFIXES.has(actionName(key.press))) {
    problems.push(`${where}: unsupported press action ${JSON.stringify(key.press)}`)
  }
  for (const field of ['longPress', 'repeat', 'swipe', 'doubleTap']) {
    if (key[field] !== undefined && !ACTION_PREFIXES.has(actionName(key[field]))) {
      problems.push(`${where}: unsupported ${field} action ${JSON.stringify(key[field])}`)
    }
  }
  const hasLabel = typeof key.label === 'string'
  const hasImage = typeof key.imageViewId === 'string'
  if (!hasLabel && !hasImage) problems.push(`${where}: needs either label or imageViewId`)
  if (key.alt !== undefined && !hasLabel) problems.push(`${where}: alt requires label`)
  if (key.popupMenu !== undefined) {
    if (!Array.isArray(key.popupMenu) || key.popupMenu.some((item) => typeof item !== 'string' || !item)) {
      problems.push(`${where}: popupMenu must be a non-empty string array`)
    }
  }
  if (key.popupAltPreview !== undefined && key.alt === undefined) {
    problems.push(`${where}: popupAltPreview requires alt`)
  }
}

function checkFile(file, data) {
  const problems = []
  const stats = { name: data.name, rows: 0, keys: 0, rowWidths: [] }

  if (!data || typeof data !== 'object') {
    problems.push(`${file}: root must be an object`)
    return { problems, stats }
  }
  if (typeof data.name !== 'string' || !data.name) problems.push(`${file}: missing name`)
  if (!Array.isArray(data.rows) || data.rows.length === 0) {
    problems.push(`${file}: rows must be a non-empty array`)
    return { problems, stats }
  }

  data.rows.forEach((row, rowIndex) => {
    if (!row || !Array.isArray(row.keys) || row.keys.length === 0) {
      problems.push(`${file} row ${rowIndex}: keys must be a non-empty array`)
      return
    }
    stats.rows++
    stats.keys += row.keys.length
    let sum = 0
    let zeroWidth = 0
    row.keys.forEach((key, keyIndex) => {
      checkKey(file, rowIndex, keyIndex, key, problems)
      if (key && typeof key === 'object') {
        sum += Number.isFinite(key.width) ? key.width : 0
        if (key.width === 0) zeroWidth++
      }
    })
    stats.rowWidths.push(Number(sum.toFixed(4)))
    if (sum > 1.0001) problems.push(`${file} row ${rowIndex}: widths sum to ${sum}, > 1`)
    if (zeroWidth > 1) problems.push(`${file} row ${rowIndex}: more than one zero-width key`)
  })

  return { problems, stats }
}

function main() {
  const results = []
  const allProblems = []

  for (const file of FILES) {
    const abs = path.join(DIR, file)
    if (!fs.existsSync(abs)) {
      console.error(`missing ${abs}`)
      process.exit(2)
    }
    let data
    try {
      data = JSON.parse(fs.readFileSync(abs, 'utf8'))
    } catch (error) {
      console.error(`${file}: invalid JSON: ${error.message}`)
      process.exit(1)
    }
    const { problems, stats } = checkFile(file, data)
    results.push({ file, ...stats, problems })
    allProblems.push(...problems)
  }

  if (jsonOut) {
    console.log(JSON.stringify({ ok: allProblems.length === 0, results, problems: allProblems }, null, 2))
  } else {
    for (const result of results) {
      console.log(`${result.file}: ${result.name}, ${result.rows} rows, ${result.keys} keys, ` +
        `row widths [${result.rowWidths.join(', ')}]`)
      result.problems.forEach((problem) => console.log(`  ! ${problem}`))
    }
    console.log(allProblems.length === 0
      ? 'OK: layout contracts are structurally valid'
      : `FAILED: ${allProblems.length} problem(s)`)
  }

  process.exit(allProblems.length === 0 ? 0 : 1)
}

main()
