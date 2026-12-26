#!/usr/bin/env node
// UNI-6: verify the gesture semantics contract, its source anchors and the
// localized labels of the available actions.
//
// Usage:
//   node tools/contracts/check-gestures.mjs [--json]
//
// Exit codes: 0 = ok, 1 = contract violation, 2 = missing input.

import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { checkG64CandidateMenu } from './g64-menu-check.mjs'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const ROOT = path.resolve(HERE, '..', '..')
const CONTRACT_PATH = path.join(HERE, 'gestures.json')
const JSON_OUT = process.argv.includes('--json')

const failures = []
const warnings = []
const stats = { anchors: 0, snippets: 0, guideStrings: 0, knownGaps: 0 }

function fail(message) {
  failures.push(message)
}

function warn(message) {
  warnings.push(message)
}

function read(relative) {
  const absolute = path.join(ROOT, relative)
  if (!fs.existsSync(absolute)) {
    fail(`missing file: ${relative}`)
    return null
  }
  return fs.readFileSync(absolute, 'utf8')
}

function decodeXml(text) {
  return text
    .replaceAll('&lt;', '<')
    .replaceAll('&gt;', '>')
    .replaceAll('&quot;', '"')
    .replaceAll('&apos;', "'")
    .replaceAll('&amp;', '&')
}

function parseGuideStrings(xml) {
  const strings = new Map()
  const pattern = /<string\s+name="([^"]+)"[^>]*>([\s\S]*?)<\/string>/g
  for (const match of xml.matchAll(pattern)) {
    strings.set(match[1], decodeXml(match[2]))
  }
  return strings
}

if (!fs.existsSync(CONTRACT_PATH)) {
  console.error(`missing contract: ${path.relative(ROOT, CONTRACT_PATH)}`)
  process.exit(2)
}

let contract
try {
  contract = JSON.parse(fs.readFileSync(CONTRACT_PATH, 'utf8'))
} catch (error) {
  console.error(`invalid JSON in ${path.relative(ROOT, CONTRACT_PATH)}: ${error.message}`)
  process.exit(1)
}

if (contract.version !== 1) fail(`contract.version must be 1, got ${contract.version}`)
if (typeof contract.description !== 'string' || contract.description.length === 0) {
  fail('contract.description is required')
}
for (const section of ['space', 'backspace', 'candidateLongPress']) {
  if (contract[section] === null || typeof contract[section] !== 'object') {
    fail(`contract.${section} is required`)
  }
}

// 1. The 10dp selection swipe threshold is shared by space and backspace.
const selectionSwipeDp = contract.thresholds?.selectionSwipeDp
const baseKeyboard = read('app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/BaseKeyboard.kt')
const dragPolicy = read('app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/CursorDragPolicy.kt')
if (baseKeyboard !== null && dragPolicy !== null) {
  const match = dragPolicy.match(/const val SPACE_SWIPE_THRESHOLD_DP\s*=\s*([\d.]+)f/)
  if (!match) {
    fail('CursorDragPolicy.kt: SPACE_SWIPE_THRESHOLD_DP not found')
  } else {
    const actual = Number(match[1])
    if (actual !== selectionSwipeDp) {
      fail(`selectionSwipeDp mismatch: contract=${selectionSwipeDp}, CursorDragPolicy=${actual}`)
    }
  }
  if (!baseKeyboard.includes('selectionSwipeThreshold = dp(CursorDragPolicy.SPACE_SWIPE_THRESHOLD_DP)')) {
    fail('BaseKeyboard.kt: selection swipe must use the shared threshold')
  }
  if (contract.thresholds?.spaceSwipeRepeat !== true) {
    fail('contract.thresholds.spaceSwipeRepeat must be true')
  }
  if (contract.thresholds?.backspaceSwipeRepeat !== true) {
    fail('contract.thresholds.backspaceSwipeRepeat must be true')
  }
}

// 2. Source anchors: every promised snippet must still be present verbatim.
for (const anchor of contract.sourceAnchors ?? []) {
  if (typeof anchor.file !== 'string' || !Array.isArray(anchor.required)) {
    fail(`sourceAnchors entry is malformed: ${JSON.stringify(anchor)}`)
    continue
  }
  const source = read(anchor.file)
  if (source === null) continue
  stats.anchors += 1
  for (const snippet of anchor.required) {
    stats.snippets += 1
    if (!source.includes(snippet)) {
      fail(`${anchor.file}: missing anchor: ${JSON.stringify(snippet)}`)
    }
  }
}

// The old empty-actions early return was a documented gap, not a gesture requirement.
// Check its replacement and stale-action guard without requiring a local JDK.
const candidateSource = read('app/src/main/java/org/fcitx/fcitx5/android/input/candidates/horizontal/HorizontalCandidateComponent.kt')
const selectionSource = read('app/src/main/java/org/fcitx/fcitx5/android/input/candidates/horizontal/CandidateSelectionController.kt')
if (candidateSource !== null && selectionSource !== null) {
  for (const problem of checkG64CandidateMenu(candidateSource, selectionSource)) fail(`G64 candidate menu: ${problem}`)
}

// 3. Guide strings: each locale must still contain every promised phrase.
for (const guide of contract.guideStrings ?? []) {
  if (typeof guide.file !== 'string' || typeof guide.name !== 'string' || !Array.isArray(guide.contains)) {
    fail(`guideStrings entry is malformed: ${JSON.stringify(guide)}`)
    continue
  }
  const xml = read(guide.file)
  if (xml === null) continue
  const strings = parseGuideStrings(xml)
  const text = strings.get(guide.name)
  if (text === undefined) {
    fail(`${guide.file}: missing <string name="${guide.name}">`)
    continue
  }
  stats.guideStrings += 1
  for (const phrase of guide.contains) {
    if (!text.includes(phrase)) {
      fail(`${guide.file}: ${guide.name} is missing phrase: ${JSON.stringify(phrase)}`)
    }
  }
}

const preset = read('app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/KeyDefPreset.kt')
for (const key of ['SpaceKey', 'MiniSpaceKey']) {
  const body = preset?.split('class ' + key + ' : KeyDef(')[1]?.split('class ')[0]
  if (contract.space?.longPress !== null || !body?.includes('FcitxKey_space') || body.includes('Behavior.LongPress('))
    fail(key + ' must have a space tap and no default long press')
}

// 4. Known gaps are informational: they must be documented, not silently fixed.
for (const gap of contract.knownGaps ?? []) {
  if (typeof gap.id !== 'string' || typeof gap.summary !== 'string' || typeof gap.evidence !== 'string') {
    fail(`knownGaps entry is malformed: ${JSON.stringify(gap)}`)
    continue
  }
  stats.knownGaps += 1
  warn(`known gap ${gap.id}: ${gap.summary} (${gap.evidence})`)
}

const result = {
  ok: failures.length === 0,
  contract: path.relative(ROOT, CONTRACT_PATH),
  stats,
  failures,
  warnings
}

if (JSON_OUT) {
  console.log(JSON.stringify(result, null, 2))
} else {
  for (const message of warnings) console.warn(`warn: ${message}`)
  for (const message of failures) console.error(`FAIL: ${message}`)
  if (failures.length === 0) {
    console.log(
      `OK: ${stats.anchors} source anchors, ${stats.snippets} required snippets, ` +
      `${stats.guideStrings} guide strings, ${stats.knownGaps} documented gaps`
    )
  } else {
    console.error(`gesture contract: ${failures.length} violation(s)`)
  }
}

process.exit(failures.length === 0 ? 0 : 1)
