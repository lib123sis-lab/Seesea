#!/usr/bin/env node
// SPDX-License-Identifier: LGPL-2.1-or-later
/**
 * Theme asset slimming: PNG -> WebP, offline and dependency-free.
 *
 * The repository keeps the original PNGs (provenance/licensing, see RESOURCE_LICENSES.md) and the
 * Android build strips them from the APK via `ignoreAssetsPattern`. This script produces the
 * `.webp` siblings that runtime code loads and reports the size delta.
 *
 * Encoding policy:
 *   - opaque images: lossy WebP, quality 85
 *   - images with alpha: lossy RGB at quality 85 with a lossless alpha plane (alpha_quality=100),
 *     so transparent edges stay bit-exact. `--lossless-alpha` encodes whole images losslessly
 *     instead (roughly half the saving).
 *
 * Kept as PNG and still packaged (instrumented tests decode them by name; the CI asset audit and
 * RESOURCE_LICENSES.md expect the originals; nothing at runtime reads them):
 *   - theme/adelie/sway.png, theme/adelie/portrait.png
 *   - theme/liukanshan/portrait.png
 *   - theme/adelie/settings-penguin.png
 *   - theme/v057/mascots.png, theme/v057/nan-kanhai-mature.png
 *
 * Usage:
 *   node tools/optimize-theme-assets.mjs                 # dry-run: projected sizes, writes nothing
 *   node tools/optimize-theme-assets.mjs --apply         # write .webp files (idempotent)
 *   node tools/optimize-theme-assets.mjs --check         # verify every .webp exists and is fresh
 *   node tools/optimize-theme-assets.mjs --exclusions    # print the ignoreAssetsPattern fragment
 *   node tools/optimize-theme-assets.mjs --sizes         # theme + jniLibs size table
 *
 * Options: --lossless-alpha, --quiet.
 * Environment: PILLOW_PYTHON=/path/to/python (must import Pillow); common paths are tried otherwise.
 */
import { spawnSync } from 'node:child_process'
import { existsSync, readdirSync, statSync } from 'node:fs'
import { dirname, join, relative, resolve, sep } from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const ASSETS = join(ROOT, 'app', 'src', 'main', 'assets')
const THEME = join(ASSETS, 'theme')
const ICON_PNG = join(ROOT, 'app', 'src', 'main', 'res', 'drawable-nodpi', 'app_icon_full.png')
const ICON_WEBP = join(ROOT, 'app', 'src', 'main', 'res', 'drawable-nodpi', 'app_icon_full.webp')
const KEEP_PACKAGED = new Set([
  'theme/adelie/sway.png',
  'theme/adelie/portrait.png',
  'theme/liukanshan/portrait.png',
  'theme/adelie/settings-penguin.png',
  'theme/v057/mascots.png',
  'theme/v057/nan-kanhai-mature.png',
])
const DUPLICATE_ICON = 'theme/adelie/icon-master.png'
const DUPLICATE_ICON_PATH = join(ASSETS, DUPLICATE_ICON)
const MIB = 1024 * 1024

const PY_ENCODE = String.raw`
import json, os, sys
from PIL import Image

src, dst, mode, write = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4] == "1"
im = Image.open(src)
has_alpha = im.mode in ("RGBA", "LA") or "transparency" in im.info
buf = __import__("io").BytesIO()
if has_alpha:
    rgba = im.convert("RGBA")
    if mode == "lossless":
        rgba.save(buf, format="WEBP", lossless=True, quality=100, method=6)
    elif mode == "icon-q90":
        rgba.save(buf, format="WEBP", quality=90, alpha_quality=100, method=6)
    else:
        rgba.save(buf, format="WEBP", quality=85, alpha_quality=100, method=6)
    decoded = Image.open(__import__("io").BytesIO(buf.getvalue())).convert("RGBA")
    if decoded.getchannel("A").tobytes() != rgba.getchannel("A").tobytes():
        raise SystemExit("alpha plane changed for " + src)
else:
    q = 90 if mode == "icon-q90" else 85
    im.convert("RGB").save(buf, format="WEBP", quality=q, method=6)
data = buf.getvalue()
if write:
    open(dst, "wb").write(data)
print(json.dumps({
    "src_bytes": os.path.getsize(src),
    "dst_bytes": len(data),
    "has_alpha": has_alpha,
    "size": list(im.size),
}))
`

function findPython() {
  const candidates = [
    process.env.PILLOW_PYTHON,
    'python3',
    'python',
  ].filter(Boolean)
  for (const candidate of candidates) {
    const probe = spawnSync(candidate, ['-c', 'import PIL; print(PIL.__version__)'], { encoding: 'utf8' })
    if (probe.status === 0) return candidate
  }
  throw new Error('No Python with Pillow found; set PILLOW_PYTHON=/path/to/python')
}

function walk(dir, predicate) {
  const out = []
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) out.push(...walk(full, predicate))
    else if (predicate(full)) out.push(full)
  }
  return out
}

const rel = (full) => relative(ASSETS, full).split(sep).join('/')
const mib = (n) => (n / MIB).toFixed(2) + ' MiB'

function targets() {
  return walk(THEME, (f) => f.endsWith('.png'))
    .map((full) => ({ full, rel: rel(full) }))
    .filter((entry) => !KEEP_PACKAGED.has(entry.rel) && entry.rel !== DUPLICATE_ICON)
}

function exclusionNames(pngs) {
  const names = new Set(pngs.map((p) => p.rel.split('/').pop()))
  const outside = new Map()
  for (const full of walk(ASSETS, (f) => f.endsWith('.png'))) {
    const r = rel(full)
    if (r.startsWith('theme/')) continue
    if (!outside.has(r.split('/').pop())) outside.set(r.split('/').pop(), r)
  }
  const collisions = [...names].filter((n) => outside.has(n))
  if (collisions.length > 0) {
    throw new Error(`basename collision outside theme/: ${collisions.map((n) => `${n} (${outside.get(n)})`).join(', ')}`)
  }
  return [...names].sort()
}

function encode(python, src, dst, mode, write) {
  const result = spawnSync(python, ['-c', PY_ENCODE, src, dst, mode, write ? '1' : '0'], { encoding: 'utf8' })
  if (result.status !== 0) throw new Error(`WebP encode failed for ${src}:\n${result.stderr}`)
  return JSON.parse(result.stdout.trim())
}

function main() {
  const argv = new Set(process.argv.slice(2))
  const pngs = targets()

  if (argv.has('--exclusions')) {
    console.log(exclusionNames(pngs).join(':'))
    return
  }
  if (argv.has('--sizes')) {
    printSizes(pngs)
    return
  }

  const check = argv.has('--check')
  const apply = argv.has('--apply')
  const quiet = argv.has('--quiet')
  const mode = argv.has('--lossless-alpha') ? 'lossless' : 'alpha-q100'
  let pngBytes = 0
  let webpBytes = 0
  let written = 0
  let fresh = 0
  let stale = 0

  for (const png of pngs) {
    const webp = png.full.replace(/\.png$/, '.webp')
    pngBytes += statSync(png.full).size
    const isFresh = existsSync(webp) && statSync(webp).mtimeMs >= statSync(png.full).mtimeMs
    if (check) {
      if (isFresh) fresh++
      else {
        stale++
        console.error(`missing/stale: ${rel(webp)}`)
      }
      continue
    }
    if (apply && isFresh) {
      webpBytes += statSync(webp).size
      fresh++
      continue
    }
    const result = encode(findPythonCached(), png.full, webp, mode, apply)
    webpBytes += result.dst_bytes
    written++
    if (!quiet && apply) console.log(`  ${png.rel}: ${result.src_bytes} -> ${result.dst_bytes}`)
  }

  if (check) {
    const ok = stale === 0
    console.log(ok ? `OK: ${fresh} WebP files present and fresher than their PNG source.` : `FAIL: ${stale} missing or stale.`)
    process.exitCode = ok ? 0 : 1
    return
  }

  if (apply) syncLauncherIcon(findPythonCached(), mode)

  const iconPng = existsSync(ICON_PNG) ? statSync(ICON_PNG).size : 0
  const iconWebp = existsSync(ICON_WEBP) ? statSync(ICON_WEBP).size : 0
  console.log(
    `theme PNG -> WebP (${mode}): ${pngs.length} files, ${mib(pngBytes)} -> ${mib(webpBytes)}, ` +
      `save ${mib(pngBytes - webpBytes)}` +
      (apply ? ` (${written} written, ${fresh} up-to-date)` : ' (dry-run; pass --apply to write)')
  )
  if (iconPng > 0 && iconWebp > 0) console.log(`launcher icon: ${mib(iconPng)} -> ${mib(iconWebp)}`)
  if (apply) {
    console.log(`duplicate icon ${DUPLICATE_ICON}: ${existsSync(join(ASSETS, DUPLICATE_ICON)) ? 'still present (delete separately)' : 'absent'}`)
  }
}

let pythonCache
function findPythonCached() {
  pythonCache ??= findPython()
  return pythonCache
}

function syncLauncherIcon(python, mode) {
  if (!existsSync(ICON_PNG)) return
  const before = statSync(ICON_PNG).size
  const result = encode(python, ICON_PNG, ICON_WEBP, 'icon-q90', true)
  console.log(`launcher icon: app_icon_full.png ${mib(before)} -> app_icon_full.webp ${mib(result.dst_bytes)} (save ${mib(before - result.dst_bytes)})`)
}

function printSizes(pngs) {
  const converted = pngs.filter((p) => p.rel !== DUPLICATE_ICON)
  const pngTotal = converted.reduce((sum, p) => sum + statSync(p.full).size, 0)
  const webpMissing = converted.filter((p) => !existsSync(p.full.replace(/\.png$/, '.webp')))
  const webpTotal = converted.reduce((sum, p) => {
    const webp = p.full.replace(/\.png$/, '.webp')
    return sum + (existsSync(webp) ? statSync(webp).size : 0)
  }, 0)
  console.log('assets/theme (kept PNGs and the duplicate icon are excluded from "converted"):')
  console.log(`  source PNG : ${mib(pngTotal)} (${converted.length} files)`)
  console.log(`  WebP       : ${mib(webpTotal)} (${converted.length - webpMissing.length}/${converted.length} files)`)
  if (webpMissing.length === 0) console.log(`  saved      : ${mib(pngTotal - webpTotal)}`)
  else console.log(`  missing    : ${webpMissing.length} (run with --apply)`)
  if (existsSync(DUPLICATE_ICON_PATH)) {
    console.log(`duplicate icon still present: ${mib(statSync(DUPLICATE_ICON_PATH).size)} (${DUPLICATE_ICON})`)
  }
  if (existsSync(ICON_PNG) && existsSync(ICON_WEBP)) {
    console.log(`launcher icon: ${mib(statSync(ICON_PNG).size)} -> ${mib(statSync(ICON_WEBP).size)}`)
  }
  for (const [label, dir] of [
    ['app jniLibs', join(ROOT, 'app', 'src', 'main', 'jniLibs')],
    ['tools/full-voice jniLibs', join(ROOT, 'tools', 'full-voice', 'jniLibs')],
  ]) {
    if (!existsSync(dir)) continue
    const files = walk(dir, (f) => f.endsWith('.so'))
    const total = files.reduce((sum, f) => sum + statSync(f).size, 0)
    console.log(`${label}: ${mib(total)} (${files.length} .so)`)
  }
}

main()
