#!/usr/bin/env node
/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * AES-6: verify the built-in theme palettes against WCAG 2.1 contrast minima.
 *
 * The themes are Kotlin `Theme.Builtin(...)` literals in ThemePreset.kt, so this script reads
 * that file directly instead of duplicating a palette table (which would drift). No npm
 * dependencies: plain Node ESM + fs/path.
 *
 * Usage:
 *   node tools/theme/check_contrast.mjs            # human table, exit 1 on failure
 *   node tools/theme/check_contrast.mjs --json     # machine-readable report
 *
 * Thresholds: 4.5:1 for body/small text, 3:1 for large text (WCAG 1.4.3 / 1.4.11).
 */
import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = resolve(HERE, '..', '..')
const PRESET_PATH = resolve(
    REPO_ROOT,
    'app/src/main/java/org/fcitx/fcitx5/android/data/theme/ThemePreset.kt'
)

const BODY_TEXT = 4.5
const LARGE_TEXT = 3.0

/** Pairs that must stay readable; fg/bg are Theme.Builtin property names. */
const PAIRS = [
    { id: 'keyText / keyBackground', fg: 'keyTextColor', bg: 'keyBackgroundColor', min: BODY_TEXT },
    { id: 'candidateText / keyBackground', fg: 'candidateTextColor', bg: 'keyBackgroundColor', min: BODY_TEXT },
    { id: 'candidateLabel / keyBackground', fg: 'candidateLabelColor', bg: 'keyBackgroundColor', min: BODY_TEXT },
    { id: 'candidateComment / keyBackground', fg: 'candidateCommentColor', bg: 'keyBackgroundColor', min: BODY_TEXT },
    { id: 'altKeyText / altKeyBackground', fg: 'altKeyTextColor', bg: 'altKeyBackgroundColor', min: BODY_TEXT },
    { id: 'accentKeyText / accentKeyBackground', fg: 'accentKeyTextColor', bg: 'accentKeyBackgroundColor', min: LARGE_TEXT },
    { id: 'popupText / popupBackground', fg: 'popupTextColor', bg: 'popupBackgroundColor', min: BODY_TEXT },
    { id: 'activeForeground / activeBackground', fg: 'genericActiveForegroundColor', bg: 'genericActiveBackgroundColor', min: BODY_TEXT },
    { id: 'bar text / barColor', fg: 'keyTextColor', bg: 'barColor', min: LARGE_TEXT },
    { id: 'title text / backgroundColor', fg: 'keyTextColor', bg: 'backgroundColor', min: LARGE_TEXT }
]

function parseThemes(source) {
    const marker = 'Theme.Builtin('
    const themes = []
    let cursor = 0
    while ((cursor = source.indexOf(marker, cursor)) >= 0) {
        const bodyStart = cursor + marker.length
        let depth = 0
        let end = bodyStart
        for (; end < source.length; end++) {
            const ch = source[end]
            if (ch === '(') depth++
            else if (ch === ')') {
                if (depth === 0) break
                depth--
            }
        }
        const body = source.slice(bodyStart, end)
        const name = body.match(/name\s*=\s*"([^"]+)"/)?.[1]
        const isDark = body.match(/isDark\s*=\s*(true|false)/)?.[1] === 'true'
        const colors = {}
        for (const match of body.matchAll(/([A-Za-z][A-Za-z0-9]*)\s*=\s*(0x[0-9a-fA-F]{8})/g)) {
            colors[match[1]] = Number.parseInt(match[2], 16) >>> 0
        }
        if (name) themes.push({ name, isDark, colors })
        cursor = end + 1
    }
    return themes
}

function channel(color, shift) {
    return (color >>> shift) & 0xff
}

function overlay(fg, bg) {
    const alpha = channel(fg, 24) / 255
    if (alpha >= 1) return fg
    const blend = (shift) =>
        Math.round(channel(fg, shift) * alpha + channel(bg, shift) * (1 - alpha))
    return (0xff000000 | (blend(16) << 16) | (blend(8) << 8) | blend(0)) >>> 0
}

function luminance(color) {
    const srgb = [channel(color, 16), channel(color, 8), channel(color, 0)].map((v) => {
        const c = v / 255
        return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4
    })
    return 0.2126 * srgb[0] + 0.7152 * srgb[1] + 0.0722 * srgb[2]
}

function contrast(fg, bg) {
    const a = luminance(fg)
    const b = luminance(bg)
    return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05)
}

/**
 * Resolve a possibly translucent color over the theme's opaque background, so transparent
 * keyboard style (keyBackground = 0x00ffffff, barColor = 0x00000000) is compared against what
 * the user actually sees instead of reporting a spurious 1:1 pairing.
 */
function resolveOver(color, base) {
    return channel(color, 24) === 255 ? color : overlay(color, base)
}

function hex(color) {
    return `#${(color & 0xffffff).toString(16).padStart(6, '0')}`
}

function audit(themes) {
    const rows = []
    for (const theme of themes) {
        const base = theme.colors.backgroundColor ?? 0xff000000
    for (const pair of PAIRS) {
            const fg = theme.colors[pair.fg]
            const bg = theme.colors[pair.bg]
            if (fg === undefined || bg === undefined) {
                rows.push({
                    theme: theme.name,
                    dark: theme.isDark,
                    pair: pair.id,
                    fg: null,
                    bg: null,
                    ratio: null,
                    min: pair.min,
                    pass: false,
                    missing: true
                })
                continue
            }
            const resolvedBg = resolveOver(bg, base)
            const resolvedFg = resolveOver(fg, resolvedBg)
            const ratio = contrast(resolvedFg, resolvedBg)
            rows.push({
                theme: theme.name,
                dark: theme.isDark,
                pair: pair.id,
                fg: hex(resolvedFg),
                bg: hex(resolvedBg),
                ratio,
                min: pair.min,
                pass: ratio + 1e-9 >= pair.min
            })
        }
    }
    return rows
}

function printTable(rows) {
    const themeWidth = Math.max(5, ...rows.map((r) => r.theme.length))
    const pairWidth = Math.max(4, ...rows.map((r) => r.pair.length))
    console.log(
        `${'theme'.padEnd(themeWidth)}  ${'pair'.padEnd(pairWidth)}  ${'fg'.padEnd(7)}  ${'bg'.padEnd(7)}  ${'ratio'.padStart(5)}  ${'min'.padStart(3)}  result`
    )
    for (const row of rows) {
        const result = row.missing ? 'MISSING' : row.pass ? 'PASS' : 'FAIL'
        const ratio = row.ratio === null ? '  -  ' : row.ratio.toFixed(2)
        console.log(
            `${row.theme.padEnd(themeWidth)}  ${row.pair.padEnd(pairWidth)}  ${(row.fg ?? '-').padEnd(7)}  ${(row.bg ?? '-').padEnd(7)}  ${ratio.padStart(5)}  ${String(row.min).padStart(3)}  ${result}`
        )
    }
}

const source = readFileSync(PRESET_PATH, 'utf8')
const themes = parseThemes(source)
if (themes.length === 0) {
    console.error(`No Theme.Builtin blocks found in ${PRESET_PATH}`)
    process.exit(2)
}

const rows = audit(themes)
const failures = rows.filter((row) => !row.pass)
const json = process.argv.includes('--json')

if (json) {
    console.log(JSON.stringify({ themes: themes.length, checks: rows.length, failures: failures.length, rows }, null, 2))
} else {
    printTable(rows)
    console.log('')
    console.log(`Themes: ${themes.length}  checks: ${rows.length}  failures: ${failures.length}`)
    if (failures.length > 0) {
        console.log('Failed pairs:')
        for (const row of failures) {
            console.log(`  - ${row.theme}: ${row.pair} (${row.missing ? 'missing color' : `${row.ratio.toFixed(2)} < ${row.min}`})`)
        }
    }
}

process.exitCode = failures.length > 0 ? 1 : 0
