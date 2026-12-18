// SPDX-License-Identifier: LGPL-2.1-or-later
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { mkdtempSync, mkdirSync, readFileSync, copyFileSync, writeFileSync, rmSync, realpathSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { spawnSync } from 'node:child_process'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..')
const hash = text => createHash('sha256').update(text).digest('hex')
const pythonCommand = () => [process.env.PYTHON, 'python3', 'python'].filter(Boolean).find(command => {
  const probe = spawnSync(command, ['--version'], { encoding: 'utf8' })
  return probe.status === 0 && /Python 3\./.test(probe.stdout + probe.stderr)
})

test('host and CI name the integrity gate without claiming regeneration', () => {
  const host = readFileSync(join(root, 'tools/ci/run_checks.mjs'), 'utf8')
  const ci = readFileSync(join(root, '.github/workflows/conventions.yml'), 'utf8')
  assert.match(host, /nine-key asset integrity and curated coverage \(not regeneration\)/)
  assert.match(host, /tools\/check-ninekey-assets\.mjs', '--check'/)
  assert.match(ci, /Nine-key asset integrity and curated coverage \(not regeneration\)/)
  assert.match(ci, /node tools\/check-ninekey-assets\.mjs --check/)
  assert.doesNotMatch(host, /tools\/lexicon\/check-t9-index\.mjs/)
  assert.doesNotMatch(ci, /tools\/lexicon\/check-t9-index\.mjs/)
})

test('descriptor integrity detects synthetic word removal and reordering', () => {
  const fixture = mkdtempSync(join(tmpdir(), 't9-integrity-'))
  try {
    const checker = join(fixture, 'tools/contracts/check-descriptor.mjs')
    const assets = join(fixture, 'app/src/main/assets')
    const relative = 'usr/share/fcitx5/pinyin/'
    mkdirSync(dirname(checker), { recursive: true })
    mkdirSync(join(assets, relative), { recursive: true })
    copyFileSync(join(root, 'tools/contracts/check-descriptor.mjs'), checker)
    const originals = {
      [`${relative}customphrase`]: '# fixture\n',
      [`${relative}t9-en.txt`]: '# fixture\n',
      [`${relative}t9-index.txt`]: '#t9-index v2\n59=甲乙|丁甲\n',
    }
    const files = {}
    for (const [name, content] of Object.entries(originals)) {
      writeFileSync(join(assets, name), content)
      files[name] = hash(content)
    }
    const payload = Object.entries(files).sort(([a], [b]) => a < b ? -1 : a > b ? 1 : 0)
      .map(([key, value]) => key + value).join(', ')
    writeFileSync(join(assets, 'descriptor.json'), JSON.stringify({ files, symlinks: {}, sha256: hash(payload) }))
    const run = () => spawnSync(process.execPath, [checker, '--quick'], { encoding: 'utf8' })
    assert.equal(run().status, 0)
    const index = join(assets, `${relative}t9-index.txt`)
    writeFileSync(index, '#t9-index v2\n59=丁甲|甲乙\n')
    assert.equal(run().status, 1, 'reordering must invalidate recorded digest')
    writeFileSync(index, '#t9-index v2\n59=甲乙\n')
    assert.equal(run().status, 1, 'removal must invalidate recorded digest')
  } finally {
    const canonical = realpathSync(fixture)
    const prefix = join(realpathSync(tmpdir()), 't9-integrity-')
    if (!canonical.startsWith(prefix)) throw new Error('unexpected test fixture path')
    rmSync(canonical, { recursive: true, force: true })
  }
})

test('regeneration comparison fails closed when a source is missing', t => {
  const python = pythonCommand()
  if (!python) return t.skip('Python 3 unavailable; CI supplies it')
  const fixture = mkdtempSync(join(tmpdir(), 't9-source-'))
  try {
    const missing = join(fixture, 'missing-source.txt')
    const result = spawnSync(python, [join(root, 'tools/gen_t9_index.py'), '--check',
      '--modern', missing, '--sogou', missing, '--hotwords', missing,
      '--out-index', join(fixture, 'index.txt'), '--out-full', join(fixture, 'full.txt')],
    { encoding: 'utf8' })
    assert.equal(result.status, 2)
    assert.match(result.stderr, /source missing/)
    assert.doesNotMatch(result.stdout, /assets match the generator/)
  } finally {
    const canonical = realpathSync(fixture)
    const prefix = join(realpathSync(tmpdir()), 't9-source-')
    if (!canonical.startsWith(prefix)) throw new Error('unexpected test fixture path')
    rmSync(canonical, { recursive: true, force: true })
  }
})

test('aggregate checks the generator workspace and reports missing sources as incomplete', t => {
  const python = pythonCommand()
  if (!python) return t.skip('Python 3 unavailable; CI supplies it')
  const fixture = mkdtempSync(join(tmpdir(), 't9-workspace-'))
  try {
    const repo = join(fixture, 'repo')
    mkdirSync(join(repo, 'tools'), { recursive: true })
    copyFileSync(join(root, 'tools/check-ninekey-all.mjs'), join(repo, 'tools/check-ninekey-all.mjs'))
    writeFileSync(join(repo, 'tools/check-ninekey-assets.mjs'), '')
    writeFileSync(join(repo, 'tools/verify_t9_assets.py'), '')
    writeFileSync(join(repo, 'tools/verify_t9_schema.py'), '')
    for (const source of [
      'work/t9-corpus6.txt',
      'lexicon-t7/out/sogou-v3/source/sogou-cn.txt',
      'dictionary-private-source-20261023/sogou-import-test/official-hotwords.txt',
    ]) {
      const file = join(fixture, source)
      mkdirSync(dirname(file), { recursive: true })
      writeFileSync(file, 'synthetic fixture\n')
    }
    const result = spawnSync(process.execPath,
      [join(repo, 'tools/check-ninekey-all.mjs'), '--json', '--keep-going', '--python', python],
      { encoding: 'utf8' })
    assert.equal(result.status, 2, result.stderr)
    const report = JSON.parse(result.stdout)
    assert.equal(report.ok, false)
    assert.equal(report.incomplete, true)
    const generator = report.steps.find(step => step.name === 'index-generator')
    assert.equal(generator.status, 'skip')
    assert.match(generator.reason, /sogou-v3-ext\/sogou-extended\.txt/)
  } finally {
    const canonical = realpathSync(fixture)
    const prefix = join(realpathSync(tmpdir()), 't9-workspace-')
    if (!canonical.startsWith(prefix)) throw new Error('unexpected test fixture path')
    rmSync(canonical, { recursive: true, force: true })
  }
})
