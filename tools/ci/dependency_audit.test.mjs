// SPDX-License-Identifier: LGPL-2.1-or-later
// S4 依赖审计脚本的单元测试：node --test tools/ci/dependency_audit.test.mjs

import { test } from 'node:test'
import assert from 'node:assert/strict'

import {
  parseCatalog,
  buildInventory,
  diffInventory,
  makeLock,
  buildOsvPayload,
  collectVulnerabilities,
  resolvedInventory,
} from './dependency_audit.mjs'

const CATALOG = `
[versions]
kotlin = "2.2.21"
lifecycle = "2.9.4"

[libraries]
kotlinx-coroutines = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-android", version = "1.10.2" }
androidx-lifecycle-runtime = { module = "androidx.lifecycle:lifecycle-runtime-ktx", version.ref = "lifecycle" }
aboutlibraries = { group = "com.mikepenz", name = "aboutlibraries", version = "12.2.4" }
local-jar = { module = "local:jar", version = null }

[plugins]
kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }
`

test('解析 version 字面量、version.ref 与 group/name 形式', () => {
  const catalog = parseCatalog(CATALOG)
  const byAlias = new Map(catalog.libraries.map((d) => [d.alias, d]))
  assert.equal(byAlias.get('kotlinx-coroutines').version, '1.10.2')
  assert.equal(byAlias.get('androidx-lifecycle-runtime').version, '2.9.4')
  assert.equal(byAlias.get('aboutlibraries').coordinate, 'com.mikepenz:aboutlibraries')
  assert.equal(catalog.plugins[0].version, '2.2.21')
})

test('清单只收有 group:artifact 且有版本的条目', () => {
  const inventory = buildInventory(parseCatalog(CATALOG))
  const coordinates = inventory.map((d) => d.coordinate)
  assert.deepEqual(coordinates, [
    'androidx.lifecycle:lifecycle-runtime-ktx',
    'com.mikepenz:aboutlibraries',
    'org.jetbrains.kotlinx:kotlinx-coroutines-android',
  ])
  assert.ok(!coordinates.some((c) => c.includes('kotlin-gradle-plugin')))
})

test('diffInventory 能分辨新增/删除/改版本', () => {
  const lock = makeLock([
    { alias: 'a', coordinate: 'g:same', version: '1.0.0' },
    { alias: 'b', coordinate: 'g:bumped', version: '1.0.0' },
    { alias: 'c', coordinate: 'g:gone', version: '1.0.0' },
  ])
  const inventory = [
    { alias: 'a', coordinate: 'g:same', version: '1.0.0' },
    { alias: 'b', coordinate: 'g:bumped', version: '2.0.0' },
    { alias: 'd', coordinate: 'g:new', version: '3.0.0' },
  ]
  const diff = diffInventory(lock, inventory)
  assert.deepEqual(diff.added, [{ coordinate: 'g:new', version: '3.0.0' }])
  assert.deepEqual(diff.removed, [{ coordinate: 'g:gone', version: '1.0.0' }])
  assert.deepEqual(diff.changed, [{ coordinate: 'g:bumped', from: '1.0.0', to: '2.0.0' }])
})

test('相同清单比对无漂移', () => {
  const inventory = buildInventory(parseCatalog(CATALOG))
  const diff = diffInventory(makeLock(inventory), inventory)
  assert.equal(diff.added.length + diff.removed.length + diff.changed.length, 0)
})

test('OSV 请求体使用 Maven 生态与精确版本', () => {
  const payload = buildOsvPayload([
    { alias: 'x', coordinate: 'androidx.core:core-ktx', version: '1.16.0' },
  ])
  assert.deepEqual(payload, {
    queries: [{ package: { name: 'androidx.core:core-ktx', ecosystem: 'Maven' }, version: '1.16.0' }],
  })
})

test('把 OSV 响应压平成命中列表，空结果不产生条目', () => {
  const inventory = [
    { alias: 'a', coordinate: 'g:a', version: '1.0.0' },
    { alias: 'b', coordinate: 'g:b', version: '2.0.0' },
  ]
  const findings = collectVulnerabilities(inventory, {
    results: [{ vulns: [{ id: 'GHSA-xxxx' }, { id: 'OSV-1234' }] }, {}],
  })
  assert.deepEqual(findings, [
    { coordinate: 'g:a', version: '1.0.0', ids: ['GHSA-xxxx', 'OSV-1234'] },
  ])
})

test('OSV 不完整响应必须报告失败', () => {
  const inventory = [{ alias: 'a', coordinate: 'g:a', version: '1.0.0' }]
  assert.throws(() => collectVulnerabilities(inventory, {}), /OSV/)
  assert.deepEqual(collectVulnerabilities(inventory, { results: [{}] }), [])
})

test('OSV malformed or truncated result cannot be treated as no findings', () => {
  const inventory = [{ coordinate: 'g:a', version: '1.0' }, { coordinate: 'g:b', version: '2.0' }]
  assert.throws(() => collectVulnerabilities(inventory, {}), /OSV/)
  assert.throws(() => collectVulnerabilities(inventory, {results:[{}]}), /OSV/)
  assert.throws(() => collectVulnerabilities(inventory, {results:[{}, {vulns: 'bad'}]}), /OSV/)
  assert.throws(() => collectVulnerabilities(inventory, {results:[{}, {vulns: [{}]}]}), /OSV/)
  assert.throws(() => collectVulnerabilities(inventory, {results:[{}, {next_page_token: "more"}]}), /OSV/)
  assert.deepEqual(collectVulnerabilities(inventory, {results:[{}, {}]}), [])
})

test('CLI rejects truncated or paginated OSV responses without printing a clean scan', async () => {
  const { mkdtempSync, mkdirSync, writeFileSync, rmSync } = await import('node:fs')
  const { tmpdir } = await import('node:os')
  const { join } = await import('node:path')
  const { spawnSync } = await import('node:child_process')
  const { fileURLToPath, pathToFileURL } = await import('node:url')
  const root = mkdtempSync(join(tmpdir(), 'audit-fixture-'))
  try {
    mkdirSync(join(root, 'gradle'))
    writeFileSync(join(root, 'gradle', 'libs.versions.toml'), '[libraries]\nx = { module = "g:a", version = "1.0" }\n')
    const script = fileURLToPath(new URL('./dependency_audit.mjs', import.meta.url))
    for (const data of [{}, {results: []}, {results: [{next_page_token: 'next'}]}]) {
      const mock = join(root, 'mock.mjs')
      writeFileSync(mock, `globalThis.fetch = async () => ({ ok: true, json: async () => (${JSON.stringify(data)}) })`)
      for (const reportOnly of [false, true]) {
        const args = ['--import', pathToFileURL(mock).href, script, '--osv']
        if (reportOnly) args.push('--report-only')
        const result = spawnSync(process.execPath, args, {cwd: root, encoding: 'utf8'})
        assert.equal(result.status, 1, result.stderr)
        assert.match(result.stderr, /审计未完成/)
        assert.doesNotMatch(result.stdout, /未命中已知漏洞/)
      }
    }
  } finally { rmSync(root, {recursive: true, force: true}) }
})

test('resolved inventory includes exact runtime and buildscript transitives without inventing Maven coordinates for native files', () => {
  const graph = {
    schema: 1, target: ':app',
    configurations: {
      debugRuntimeClasspath: {modules:[{group:'g',name:'app',version:'1.0'}, {group:'g',name:'transitive',version:'2.0'}], localFiles:[]},
      releaseRuntimeClasspath: {modules:[{group:'g',name:'app',version:'1.0'}], localFiles:[]},
      debugAndroidTestRuntimeClasspath: {modules:[], localFiles:[]},
    },
    buildscriptClasspaths: {':':[{group:'org.example',name:'build-plugin',version:'3.0'}]},
    localArtifacts:[{path:'app/libs/x.jar',sha256:'a'.repeat(64),bytes:2,gitLfsPointer:false}],
    nativeFiles:[{path:'app/src/main/jniLibs/arm64-v8a/libx.so',sha256:'b'.repeat(64),bytes:2,gitLfsPointer:false}],
  }
  const result = resolvedInventory(graph)
  assert.deepEqual(result.dependencies.map(d => `${d.coordinate}:${d.version}`), ['g:app:1.0','g:transitive:2.0','org.example:build-plugin:3.0'])
  assert.equal(result.localArtifacts.length, 1)
  assert.equal(result.nativeFiles.length, 1)
  assert.throws(() => resolvedInventory({...graph, configurations: {debugRuntimeClasspath: {error:'unresolved'}}}), /inventory/i)
  assert.throws(() => resolvedInventory({...graph, nativeFiles:[{path:'x.so', sha256:'oops', bytes:2}]}), /inventory/i)
  assert.throws(() => resolvedInventory({...graph, configurations: Object.fromEntries(Object.keys(graph.configurations).map(name => [name, {modules:[], localFiles:[]}])) , buildscriptClasspaths: {':':[]}}), /inventory/i)
  assert.throws(() => resolvedInventory({...graph, configurations: {...graph.configurations, releaseRuntimeClasspath:{modules: null}}}), /inventory/i)
})
test('resolved CLI checks coverage and queries the selected graph only with explicit opt-in', async () => {
  const { mkdtempSync, mkdirSync, writeFileSync, readFileSync, rmSync } = await import('node:fs')
  const { tmpdir } = await import('node:os')
  const { join } = await import('node:path')
  const { spawnSync } = await import('node:child_process')
  const { fileURLToPath, pathToFileURL } = await import('node:url')
  const root = mkdtempSync(join(tmpdir(), 'audit-resolved-'))
  try {
    mkdirSync(join(root,'gradle')); mkdirSync(join(root,'tools','ci'),{recursive:true})
    writeFileSync(join(root,'gradle','libs.versions.toml'), '[libraries]\nx = { module = "g:a", version = "1.0" }\n')
    writeFileSync(join(root,'tools','ci','dependency_lock.json'), JSON.stringify({dependencies:[{coordinate:'g:a',version:'1.0'}]}))
    const graph={schema:1,target:':app', configurations:{
      debugRuntimeClasspath:{modules:[{group:'g',name:'a',version:'1.0'},{group:'g',name:'transitive',version:'2.0'}],localFiles:[]},
      releaseRuntimeClasspath:{modules:[{group:'g',name:'a',version:'1.0'}],localFiles:[]},
      debugAndroidTestRuntimeClasspath:{modules:[],localFiles:[]}},
      buildscriptClasspaths:{':':[{group:'g',name:'plugin',version:'3.0'}]},localArtifacts:[],nativeFiles:[]}
    const path=join(root,'graph.json'); writeFileSync(path,JSON.stringify(graph))
    const script=fileURLToPath(new URL('./dependency_audit.mjs',import.meta.url))
    const check=spawnSync(process.execPath,[script,'--resolved',path,'--check','--json'],{cwd:root,encoding:'utf8'})
    assert.equal(check.status,1,check.stderr)
    assert.deepEqual(JSON.parse(check.stdout).added.map(x=>x.coordinate),['g:plugin','g:transitive'])
    const mock=join(root,'mock.mjs')
    writeFileSync(mock, `import {writeFileSync} from 'node:fs'; globalThis.fetch=async (_url,opts)=>{const q=JSON.parse(opts.body).queries;writeFileSync('payload.json',opts.body);return {ok:true,json:async()=>({results:q.map(()=>({}))})}}`)
    const scan=spawnSync(process.execPath,['--import',pathToFileURL(mock).href,script,'--resolved',path,'--osv','--json'],{cwd:root,encoding:'utf8'})
    assert.equal(scan.status,0,scan.stderr)
    const payload=JSON.parse(readFileSync(join(root,'payload.json'),'utf8'))
    assert.deepEqual(payload.queries.map(q=>`${q.package.name}:${q.version}`),['g:a:1.0','g:plugin:3.0','g:transitive:2.0'])
    const result=JSON.parse(scan.stdout)
    assert.equal(result.scope.includedBuildLogic,false)
    assert.equal(result.scope.nativeFilesNotScanned,0)
    graph.configurations.releaseRuntimeClasspath={error:'offline unresolved'}
    writeFileSync(path,JSON.stringify(graph))
    const bad=spawnSync(process.execPath,[script,'--resolved',path,'--osv'],{cwd:root,encoding:'utf8'})
    assert.equal(bad.status,2)
    assert.match(bad.stderr,/inventory incomplete/)
  } finally { rmSync(root,{recursive:true,force:true}) }
})

test('the separate convention export requires its compile and runtime configurations', () => {
  const graph = {
    schema: 1,
    target: ':convention',
    configurations: {
      compileClasspath: { modules: [{ group: 'g', name: 'compile', version: '1.0' }], localFiles: [] },
      runtimeClasspath: { modules: [{ group: 'g', name: 'runtime', version: '1.0' }], localFiles: [] },
    },
    buildscriptClasspaths: { ':': [{ group: 'g', name: 'plugin', version: '2.0' }] },
    localArtifacts: [],
    nativeFiles: [],
  }
  const result = resolvedInventory(graph)
  assert.equal(result.target, ':convention')
  assert.deepEqual(result.configurations, ['compileClasspath', 'runtimeClasspath'])
  assert.deepEqual(result.dependencies.map(({coordinate}) => coordinate), ['g:compile', 'g:plugin', 'g:runtime'])
  assert.throws(() => resolvedInventory({ ...graph, configurations: {
    compileClasspath: graph.configurations.compileClasspath,
  } }), /incomplete/)
})
