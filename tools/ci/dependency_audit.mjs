#!/usr/bin/env node
// SPDX-License-Identifier: LGPL-2.1-or-later
// S4：依赖安全审计。把 `gradle/libs.versions.toml` 里的 Maven 坐标解析成清单，
// 与本仓库锁文件比对防止“静默升级”，并可选用 OSV 在线查漏洞。
//
// 用法：
//   node tools/ci/dependency_audit.mjs --check           # 默认：与 dependency_lock.json 比对，漂移即失败
//   node tools/ci/dependency_audit.mjs --update          # 接受当前清单为新基线
//   node tools/ci/dependency_audit.mjs --resolved <json> --check  # 对比实际解析图覆盖
//   node tools/ci/dependency_audit.mjs --resolved <json> --osv    # 可选联网查已解析 Maven 组件
//   node tools/ci/dependency_audit.mjs --osv             # 联网查目录清单，有漏洞 exit 1
//   node tools/ci/dependency_audit.mjs --osv --report-only  # 只报不失败（夜间任务用）
//   node tools/ci/dependency_audit.mjs --json            # 机器可读输出
// 退出码：0 通过；1 有漂移/漏洞；2 用法或输入错误。

import { readFileSync, writeFileSync, existsSync } from 'node:fs'
import { join } from 'node:path'
import { pathToFileURL } from 'node:url'

export const LOCK_VERSION = 1
export const OSV_ENDPOINT = 'https://api.osv.dev/v1/querybatch'

/** 解析 TOML 里我们关心的小节（versions / libraries / plugins）。 */
export function parseCatalog(text) {
  const versions = Object.create(null)
  const libraries = []
  const plugins = []
  let section = ''
  for (const rawLine of text.split(/\r?\n/)) {
    const line = rawLine.trim()
    if (!line || line.startsWith('#')) continue
    const header = line.match(/^\[([A-Za-z._-]+)\]$/)
    if (header) {
      section = header[1]
      continue
    }
    if (section === 'versions') {
      const kv = line.match(/^([A-Za-z0-9_.-]+)\s*=\s*"([^"]*)"/)
      if (kv) versions[kv[1]] = kv[2]
      continue
    }
    if (section === 'libraries' || section === 'plugins') {
      const entry = line.match(/^([A-Za-z0-9_.-]+)\s*=\s*\{(.*)\}\s*$/)
      if (!entry) continue
      const alias = entry[1]
      const fields = parseInlineTable(entry[2])
      if (section === 'libraries') libraries.push(toDependency(alias, fields, versions))
      else plugins.push(toPlugin(alias, fields, versions))
    }
  }
  return { versions, libraries, plugins }
}

function parseInlineTable(body) {
  const out = Object.create(null)
  const re = /([A-Za-z0-9_.-]+)\s*=\s*"([^"]*)"/g
  let m
  while ((m = re.exec(body)) !== null) out[m[1]] = m[2]
  return out
}

function resolveVersion(fields, versions) {
  if (fields['version.ref']) return versions[fields['version.ref']] ?? null
  if (fields.version) return fields.version
  return null
}

function toDependency(alias, fields, versions) {
  let coordinate = null
  if (fields.module) coordinate = fields.module
  else if (fields.group && fields.name) coordinate = `${fields.group}:${fields.name}`
  return {
    alias,
    coordinate,
    version: resolveVersion(fields, versions),
  }
}

function toPlugin(alias, fields, versions) {
  return { alias, coordinate: fields.id ?? null, version: resolveVersion(fields, versions) }
}

/** 只保留能上 OSV 查询的条目：有 group:artifact 且有明确版本。 */
export function buildInventory(catalog) {
  const inventory = []
  for (const dep of catalog.libraries) {
    if (!dep.coordinate || !dep.version) continue
    if (!dep.coordinate.includes(':')) continue
    inventory.push({
      alias: dep.alias,
      coordinate: dep.coordinate,
      version: dep.version,
    })
  }
  return inventory.sort((a, b) => a.coordinate.localeCompare(b.coordinate))
}

/** Convert an actual Gradle resolution export into exact Maven versions. */
export function resolvedInventory(graph) {
  const configurationsByTarget = new Map([
    [':app', ['debugRuntimeClasspath', 'releaseRuntimeClasspath', 'debugAndroidTestRuntimeClasspath']],
    [':convention', ['compileClasspath', 'runtimeClasspath']],
  ])
  const required = configurationsByTarget.get(graph?.target)
  const fail = () => { throw new Error('invalid or incomplete resolved inventory') }
  if (graph?.schema !== 1 || !required || !graph.configurations ||
      !graph.buildscriptClasspaths || !Array.isArray(graph.buildscriptClasspaths[':'])) fail()
  const modules = new Map()
  const add = (items) => {
    if (!Array.isArray(items)) fail()
    for (const item of items) {
      if (![item?.group, item?.name, item?.version].every((x) => typeof x === 'string' && x.length > 0)) fail()
      const coordinate = `${item.group}:${item.name}`
      if (!/^[^:\s]+:[^:\s]+$/.test(coordinate) || /\s/.test(item.version)) fail()
      modules.set(`${coordinate}:${item.version}`, {coordinate, version: item.version})
    }
  }
  for (const name of required) {
    const config = graph.configurations[name]
    if (!config || config.error || !Array.isArray(config.localFiles)) fail()
    add(config.modules)
  }
  for (const entries of Object.values(graph.buildscriptClasspaths)) add(entries)
  if (modules.size === 0) fail()
  const checkFiles = (files) => {
    if (!Array.isArray(files)) fail()
    for (const file of files) {
      if (typeof file?.path !== 'string' || !file.path ||
          !Number.isSafeInteger(file.bytes) || file.bytes < 0 ||
          typeof file.sha256 !== 'string' || !/^[0-9a-f]{64}$/.test(file.sha256) ||
          file.gitLfsPointer !== false) fail()
    }
    return files
  }
  return {
    dependencies: [...modules.values()].sort((a,b) =>
      a.coordinate.localeCompare(b.coordinate) || a.version.localeCompare(b.version)),
    localArtifacts: checkFiles(graph.localArtifacts),
    nativeFiles: checkFiles(graph.nativeFiles),
    configurations: required,
    target: graph.target,
  }
}

/** 与锁文件做三向比对。 */
export function diffInventory(lock, inventory) {
  const before = new Map((lock.dependencies ?? []).map((d) => [d.coordinate, d.version]))
  const after = new Map(inventory.map((d) => [d.coordinate, d.version]))
  const added = []
  const removed = []
  const changed = []
  for (const [coordinate, version] of after) {
    if (!before.has(coordinate)) added.push({ coordinate, version })
    else if (before.get(coordinate) !== version) {
      changed.push({ coordinate, from: before.get(coordinate), to: version })
    }
  }
  for (const [coordinate, version] of before) {
    if (!after.has(coordinate)) removed.push({ coordinate, version })
  }
  return { added, removed, changed }
}

export function makeLock(inventory) {
  return { lockVersion: LOCK_VERSION, generatedBy: 'tools/ci/dependency_audit.mjs', dependencies: inventory }
}

/** OSV querybatch 的请求体（纯函数，便于单测）。 */
export function buildOsvPayload(inventory) {
  return {
    queries: inventory.map((dep) => ({
      package: { name: dep.coordinate, ecosystem: 'Maven' },
      version: dep.version,
    })),
  }
}

/** 把 OSV 的批量响应压平成「坐标 → 漏洞 id 列表」。 */
export function collectVulnerabilities(inventory, response) {
  const findings = []
  const results = response?.results
  if (!Array.isArray(results) || results.length !== inventory.length) {
    throw new Error('OSV returned an incomplete batch response')
  }
  for (const result of results) {
    if (!result || typeof result !== 'object' || Array.isArray(result) ||
        (result.vulns !== undefined && (!Array.isArray(result.vulns) ||
          result.vulns.some((v) => !v || typeof v.id !== 'string' || !v.id))) ||
        result.next_page_token) {
      throw new Error('OSV returned a malformed or paginated response; scan incomplete')
    }
  }
  inventory.forEach((dep, index) => {
    const vulns = results[index]?.vulns ?? []
    if (vulns.length > 0) {
      findings.push({
        coordinate: dep.coordinate,
        version: dep.version,
        ids: vulns.map((v) => v.id).filter(Boolean),
      })
    }
  })
  return findings
}

async function queryOsv(inventory) {
  const response = await fetch(OSV_ENDPOINT, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify(buildOsvPayload(inventory)),
  })
  if (!response.ok) throw new Error(`OSV HTTP ${response.status}`)
  return response.json()
}

function readCatalog(root) {
  const path = join(root, 'gradle', 'libs.versions.toml')
  if (!existsSync(path)) throw new Error(`missing ${path}`)
  return parseCatalog(readFileSync(path, 'utf8'))
}

function main(argv) {
  const root = process.cwd()
  const args = new Set(argv.slice(2))
  const json = args.has('--json')
  const lockPath = join(root, 'tools', 'ci', 'dependency_lock.json')

  let catalog
  try {
    catalog = readCatalog(root)
  } catch (error) {
    console.error(`dependency-audit: ${error.message}`)
    return 2
  }
  const catalogInventory = buildInventory(catalog)
  let resolved = null
  const rawArgs = argv.slice(2)
  const resolvedIndices = rawArgs.flatMap((value, i) => value === '--resolved' ? [i] : [])
  if (resolvedIndices.length > 1 || (resolvedIndices.length &&
      (!rawArgs[resolvedIndices[0] + 1] || rawArgs[resolvedIndices[0] + 1].startsWith('--'))) ||
      (resolvedIndices.length && args.has('--update'))) {
    console.error('dependency-audit: --resolved requires one file and cannot be combined with --update')
    return 2
  }
  if (resolvedIndices.length) {
    try {
      resolved = resolvedInventory(JSON.parse(readFileSync(rawArgs[resolvedIndices[0] + 1], 'utf8')))
    } catch (error) {
      console.error(`dependency-audit: resolved inventory incomplete (${error.message})`)
      return 2
    }
  }
  const inventory = resolved?.dependencies ?? catalogInventory

  if (args.has('--update')) {
    writeFileSync(lockPath, `${JSON.stringify(makeLock(inventory), null, 2)}\n`)
    console.log(`dependency-audit: 写入 ${inventory.length} 个坐标到 ${lockPath}`)
    return 0
  }

  if (args.has('--osv')) {
    return runOsv(inventory, { json, reportOnly: args.has('--report-only'), resolved })
  }

  if (!existsSync(lockPath)) {
    console.error('dependency-audit: 缺少 tools/ci/dependency_lock.json，请先跑 --update 并提交')
    return 1
  }
  const lock = JSON.parse(readFileSync(lockPath, 'utf8'))
  if (resolved) {
    const listed = new Map()
    for (const dep of lock.dependencies ?? []) {
      if (!listed.has(dep.coordinate)) listed.set(dep.coordinate, new Set())
      listed.get(dep.coordinate).add(dep.version)
    }
    const added = [], changed = []
    for (const dep of inventory) {
      const versions = listed.get(dep.coordinate)
      if (!versions) added.push(dep)
      else if (!versions.has(dep.version)) changed.push({coordinate:dep.coordinate, from:[...versions].sort(), to:dep.version})
    }
    const summary = {total:inventory.length, added, changed, target:resolved.target, configurations:resolved.configurations,
      localArtifacts:resolved.localArtifacts.length, nativeFiles:resolved.nativeFiles.length,
      note:'selected Gradle modules include constraints; this comparison does not query OSV'}
    if (json) console.log(JSON.stringify(summary, null, 2))
    else {
      console.log(`dependency-audit: 已解析 ${inventory.length} 个 Maven 版本；清单未覆盖 ${added.length}，版本不同 ${changed.length}`)
      for (const item of added) console.log(`  + ${item.coordinate}:${item.version}`)
      for (const item of changed) console.log(`  ~ ${item.coordinate}: ${item.from.join(',')} -> ${item.to}`)
      console.log(`dependency-audit: 依赖来源 ${summary.target}；本地归档 ${summary.localArtifacts}、原生库 ${summary.nativeFiles}`)
    }
    return added.length + changed.length === 0 ? 0 : 1
  }
  const diff = diffInventory(lock, inventory)
  const drift = diff.added.length + diff.removed.length + diff.changed.length
  if (json) {
    console.log(JSON.stringify({ total: inventory.length, ...diff }, null, 2))
  } else if (drift === 0) {
    console.log(`dependency-audit: ${inventory.length} 个 Maven 坐标与锁文件一致`)
  } else {
    for (const item of diff.added) console.error(`  + ${item.coordinate}:${item.version}`)
    for (const item of diff.removed) console.error(`  - ${item.coordinate}:${item.version}`)
    for (const item of diff.changed) console.error(`  ~ ${item.coordinate}: ${item.from} -> ${item.to}`)
    console.error('dependency-audit: 依赖清单与锁文件不一致（升级请显式跑 --update 并提交锁文件）')
  }
  return drift === 0 ? 0 : 1
}

async function runOsv(inventory, { json, reportOnly, resolved }) {
  if (resolved && !json) console.log(`dependency-audit: 查询 ${resolved.target} 的 ${resolved.configurations.join(', ')} 及构建脚本 Maven 依赖；本地归档 ${resolved.localArtifacts.length}、原生库 ${resolved.nativeFiles.length} 不属于 Maven 查询`)
  let findings
  try {
    const response = await queryOsv(inventory)
    findings = collectVulnerabilities(inventory, response)
  } catch (error) {
    console.error(`dependency-audit: OSV 审计未完成（${error.message}）`)
    return 1
  }
  if (json) {
    console.log(JSON.stringify({ total: inventory.length, findings, ...(resolved ? {scope: {target: resolved.target, configurations: resolved.configurations, buildscript: true, includedBuildLogic: resolved.target === ':convention', localArtifactsNotScanned: resolved.localArtifacts.length, nativeFilesNotScanned: resolved.nativeFiles.length}} : {}) }, null, 2))
  } else if (findings.length === 0) {
    console.log(`dependency-audit: ${inventory.length} 个坐标未命中已知漏洞`)
  } else {
    for (const finding of findings) {
      console.error(`  ! ${finding.coordinate}:${finding.version} -> ${finding.ids.join(', ')}`)
    }
    console.error(`dependency-audit: ${findings.length} 个坐标命中已知漏洞`)
  }
  if (findings.length === 0) return 0
  return reportOnly ? 0 : 1
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  Promise.resolve(main(process.argv)).then((code) => {
    process.exitCode = code
  })
}
