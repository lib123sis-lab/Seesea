#!/usr/bin/env node
// PAT-4: verify the theme color-token contract.
//
// The 21 color tokens are declared once in Theme.kt and must be represented
// consistently by Custom / Builtin / Monet / Runtime, by every ThemePreset
// builtin, and by the 2.0 / 2.1 migration strategies. DesignTokens is checked
// to remain a non-color token file so colors stay single-sourced.
//
// Usage: node tools/contracts/check-theme-tokens.mjs [--json]
// Exit codes: 0 = ok, 1 = contract violation, 2 = missing input.

import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const ROOT = path.resolve(HERE, '..', '..')
const JSON_OUT = process.argv.includes('--json')

const THEME = 'app/src/main/java/org/fcitx/fcitx5/android/data/theme/Theme.kt'
const PRESET = 'app/src/main/java/org/fcitx/fcitx5/android/data/theme/ThemePreset.kt'
const SERIALIZER = 'app/src/main/java/org/fcitx/fcitx5/android/data/theme/CustomThemeSerializer.kt'
const DESIGN_TOKENS = 'app/src/main/java/org/fcitx/fcitx5/android/ui/theme/DesignTokens.kt'

// Frozen contract. Changing this list is a token-contract change and requires
// updating every representation plus this file.
const CANONICAL = [
  'backgroundColor',
  'barColor',
  'keyboardColor',
  'keyBackgroundColor',
  'keyTextColor',
  'candidateTextColor',
  'candidateLabelColor',
  'candidateCommentColor',
  'altKeyBackgroundColor',
  'altKeyTextColor',
  'accentKeyBackgroundColor',
  'accentKeyTextColor',
  'keyPressHighlightColor',
  'keyShadowColor',
  'popupBackgroundColor',
  'popupTextColor',
  'spaceBarColor',
  'dividerColor',
  'clipboardEntryColor',
  'genericActiveBackgroundColor',
  'genericActiveForegroundColor'
]

const failures = []
const stats = { presets: 0, strategies: 0, migrations: 0 }

function fail(message) {
  failures.push(message)
}

function read(relative) {
  const absolute = path.join(ROOT, relative)
  if (!fs.existsSync(absolute)) {
    fail(`missing file: ${relative}`)
    return null
  }
  return fs.readFileSync(absolute, 'utf8')
}

function unique(values) {
  return [...new Set(values)]
}

function compareSets(label, actual, expected) {
  const actualSet = new Set(actual)
  const expectedSet = new Set(expected)
  const missing = [...expectedSet].filter(value => !actualSet.has(value))
  const extra = [...actualSet].filter(value => !expectedSet.has(value))
  if (missing.length > 0) fail(`${label}: missing tokens: ${missing.join(', ')}`)
  if (extra.length > 0) fail(`${label}: unexpected tokens: ${extra.join(', ')}`)
}

function extractBalanced(source, openIndex) {
  const open = source.indexOf('(', openIndex)
  if (open < 0) return null
  let depth = 0
  let inString = false
  for (let index = open; index < source.length; index += 1) {
    const char = source[index]
    if (inString) {
      if (char === '\\') index += 1
      else if (char === '"') inString = false
      continue
    }
    if (char === '"') inString = true
    else if (char === '(') depth += 1
    else if (char === ')') {
      depth -= 1
      if (depth === 0) return source.slice(open + 1, index)
    }
  }
  return null
}

function extractBraceBlock(source, openIndex) {
  const open = source.indexOf('{', openIndex)
  if (open < 0) return null
  let depth = 0
  for (let index = open; index < source.length; index += 1) {
    if (source[index] === '{') depth += 1
    else if (source[index] === '}') {
      depth -= 1
      if (depth === 0) return source.slice(open + 1, index)
    }
  }
  return null
}

const themeSource = read(THEME)
const presetSource = read(PRESET)
const serializerSource = read(SERIALIZER)
const designTokensSource = read(DESIGN_TOKENS)

// 1. Abstract declaration is the single source of truth.
if (themeSource !== null) {
  const abstractTokens = unique([...themeSource.matchAll(/abstract val (\w+):\s*Int/g)].map(match => match[1]))
  compareSets('Theme.kt abstract tokens', abstractTokens, CANONICAL)

  const runtimeStart = themeSource.indexOf('class Runtime(')
  const runtimeEnd = themeSource.indexOf('@Serializable', runtimeStart)
  const runtimeBlock = runtimeStart >= 0 && runtimeEnd > runtimeStart
    ? themeSource.slice(runtimeStart, runtimeEnd)
    : ''
  const runtimeTokens = unique([...runtimeBlock.matchAll(/override val (\w+)\s+get\(\)/g)]
    .map(match => match[1])
    .filter(token => CANONICAL.includes(token)))
  compareSets('Theme.Runtime tokens', runtimeTokens, CANONICAL)

  const customStart = themeSource.indexOf('data class Custom(')
  const builtinStart = themeSource.indexOf('data class Builtin(')
  const monetStart = themeSource.indexOf('data class Monet(')
  if (customStart < 0 || builtinStart < 0 || monetStart < 0) {
    fail('Theme.kt: Custom / Builtin / Monet declarations not found')
  } else {
    const customBlock = themeSource.slice(customStart, builtinStart)
    const builtinBlock = themeSource.slice(builtinStart, monetStart)
    const monetBlock = themeSource.slice(monetStart)
    for (const [label, block] of [
      ['Theme.Custom', customBlock],
      ['Theme.Builtin', builtinBlock],
      ['Theme.Monet', monetBlock]
    ]) {
      const tokens = unique([...block.matchAll(/override val (\w+):\s*Int/g)].map(match => match[1]))
      compareSets(`${label} tokens`, tokens, CANONICAL)
    }
  }
}

// 2. Every ThemePreset builtin must enumerate all 22 tokens by name.
if (presetSource !== null) {
  const callPattern = /Theme\.Builtin\(/g
  for (const match of presetSource.matchAll(callPattern)) {
    stats.presets += 1
    const body = extractBalanced(presetSource, match.index)
    if (body === null) {
      fail('ThemePreset.kt: unbalanced Theme.Builtin(...) call')
      continue
    }
    const named = new Set([...body.matchAll(/(?:^|\n)\s*([A-Za-z_]\w*)\s*=/g)].map(item => item[1]))
    for (const token of CANONICAL) {
      if (!named.has(token)) fail(`ThemePreset.kt builtin #${stats.presets}: missing ${token} = ...`)
    }
    for (const required of ['name', 'isDark']) {
      if (!named.has(required)) fail(`ThemePreset.kt builtin #${stats.presets}: missing ${required} = ...`)
    }
  }
  if (stats.presets === 0) fail('ThemePreset.kt: no Theme.Builtin(...) calls found')
}

// 3. Migration strategies: current version is newest, fallback is oldest, and
// every key written by a migration is a real token.
if (serializerSource !== null) {
  const versions = [...serializerSource.matchAll(/MigrationStrategy\("([^"]+)"[^)]*\)/g)].map(match => match[1])
  stats.strategies = versions.length
  if (versions.length === 0) fail('CustomThemeSerializer.kt: no MigrationStrategy entries found')
  const current = serializerSource.match(/CURRENT_VERSION\s*=\s*"([^"]+)"/)?.[1]
  const fallback = serializerSource.match(/FALLBACK_VERSION\s*=\s*"([^"]+)"/)?.[1]
  if (current !== versions[0]) {
    fail(`CURRENT_VERSION (${current}) must equal the first strategy (${versions[0]})`)
  }
  if (fallback !== versions[versions.length - 1]) {
    fail(`FALLBACK_VERSION (${fallback}) must equal the last strategy (${versions[versions.length - 1]})`)
  }
  if (!serializerSource.includes('knownVersions = strategies.map')) {
    fail('CustomThemeSerializer.kt: knownVersions must derive from strategies')
  }
  if (!serializerSource.includes('version !in knownVersions')) {
    fail('CustomThemeSerializer.kt: unknown versions must be rejected against knownVersions')
  }
  if (!serializerSource.includes('addVersion()')) {
    fail('CustomThemeSerializer.kt: transformSerialize must call addVersion()')
  }

  const strategyPattern = /MigrationStrategy\("([^"]+)"\)\s*\{/g
  for (const match of serializerSource.matchAll(strategyPattern)) {
    const block = extractBraceBlock(serializerSource, match.index)
    if (block === null) {
      fail(`CustomThemeSerializer.kt: unbalanced strategy block for ${match[1]}`)
      continue
    }
    const keys = unique([...block.matchAll(/put\("([^"]+)"/g)].map(item => item[1]))
    stats.migrations += keys.length
    for (const key of keys) {
      if (!CANONICAL.includes(key)) {
        fail(`CustomThemeSerializer.kt ${match[1]}: migration writes unknown token ${key}`)
      }
    }
    if (match[1] === '2.1') {
      for (const required of ['candidateTextColor', 'candidateLabelColor', 'candidateCommentColor']) {
        if (!keys.includes(required)) fail(`CustomThemeSerializer.kt 2.1: missing ${required}`)
      }
    }
    if (match[1] === '2.0') {
      for (const required of ['popupBackgroundColor', 'popupTextColor', 'genericActiveBackgroundColor', 'genericActiveForegroundColor']) {
        if (!keys.includes(required)) fail(`CustomThemeSerializer.kt 2.0: missing ${required}`)
      }
    }
  }
}

// 4. DesignTokens must stay layout/typography/motion only; colors live in Theme.kt.
if (designTokensSource !== null) {
  if (!designTokensSource.includes('object DesignTokens')) {
    fail('DesignTokens.kt: object DesignTokens not found')
  }
  if (/val\s+\w*[Cc]olor\b/.test(designTokensSource)) {
    fail('DesignTokens.kt: color tokens must not be declared here (use Theme.kt)')
  }
  if (!designTokensSource.includes('Spacing') || !designTokensSource.includes('Motion')) {
    fail('DesignTokens.kt: expected Spacing and Motion sections')
  }
}

const result = {
  ok: failures.length === 0,
  canonicalTokens: CANONICAL.length,
  presets: stats.presets,
  strategies: stats.strategies,
  migrationKeys: stats.migrations,
  failures
}

if (JSON_OUT) {
  console.log(JSON.stringify(result, null, 2))
} else if (failures.length === 0) {
  console.log(
    `OK: ${CANONICAL.length} tokens across Custom/Builtin/Monet/Runtime, ` +
    `${stats.presets} builtin presets, ${stats.strategies} migration strategies, ` +
    `${stats.migrations} migration key writes; DesignTokens has no color tokens`
  )
} else {
  for (const message of failures) console.error(`FAIL: ${message}`)
  console.error(`theme token contract: ${failures.length} violation(s)`)
}

process.exit(failures.length === 0 ? 0 : 1)
