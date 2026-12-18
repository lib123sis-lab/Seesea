#!/usr/bin/env node
/*
 * Regenerates docs/development-v058/settings-search-index.md from the two hand-maintained
 * sources: SettingsSearchCatalog.kt (destination -> title resource) and
 * SettingsSearchAliases.java (destination -> multilingual keywords).
 *
 * Run: node tools/gen-settings-search-index.mjs
 * The generated file is meant to be reviewed together with any alias change; the Kotlin test
 * SettingsSearchCoverageTest keeps the two sources from drifting apart at build time.
 */
import { readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const catalogPath = join(root, 'app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/search/SettingsSearchCatalog.kt')
const aliasPath = join(root, 'app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/search/SettingsSearchAliases.java')
const outPath = join(root, 'docs/development-v058/settings-search-index.md')

const catalog = readFileSync(catalogPath, 'utf8')
const aliases = readFileSync(aliasPath, 'utf8')

const destinations = [...catalog.matchAll(/SettingsDestination\.([A-Z_]+)\s*->\s*R\.string\.([a-z0-9_]+)/g)]
  .map((m) => ({ destination: m[1], title: m[2] }))

const aliasBlocks = [...aliases.matchAll(/case\s+([A-Z_]+)\s*:\s*return new AliasGroup\(([\s\S]*?)\);/g)]
  .map((m) => {
    const strings = [...m[2].matchAll(/^\s*"([^"]*)",?$/gm)].map((s) => s[1])
    return { destination: m[1], keywords: strings }
  })

const byDestination = new Map(aliasBlocks.map((b) => [b.destination, b]))
const rows = destinations.map(({ destination, title }) => {
  const block = byDestination.get(destination)
  const keys = block ? block.keywords.flatMap((line) => line.split(/\s+/).filter(Boolean)) : []
  const unique = [...new Set(keys)]
  return { destination, title, count: unique.length, sample: unique.slice(0, 8).join(' ') }
})

const missing = rows.filter((r) => r.count === 0).map((r) => r.destination)

const lines = [
  '# 设置搜索索引（自动生成）',
  '',
  '> 由 `node tools/gen-settings-search-index.mjs` 生成，勿手改。',
  `> 目的页面 ${rows.length} 个；无别名页面 ${missing.length} 个。`,
  '',
  '| 页面 | 标题资源 | 别名数 | 别名示例 |',
  '| --- | --- | ---: | --- |',
  ...rows.map((r) => `| ${r.destination} | ${r.title} | ${r.count} | ${r.sample} |`),
  ''
]

writeFileSync(outPath, lines.join('\n'))
console.log(`wrote ${outPath}: ${rows.length} destinations, ${missing.length} without aliases`)
if (missing.length) console.log('missing aliases:', missing.join(', '))
