// SPDX-License-Identifier: LGPL-2.1-or-later
import assert from 'node:assert/strict'
import { execFileSync, spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import test from 'node:test'

const checker = fileURLToPath(new URL('./check_conventions.mjs', import.meta.url))
const source = 'app/src/main/java/sample/Example.kt'

function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), 'source-conventions-'))
  t.after(() => rmSync(root, { recursive: true, force: true }))
  function write(file, content) {
    const dest = join(root, file)
    mkdirSync(dirname(dest), { recursive: true })
    writeFileSync(dest, content)
  }
  function check(base = '', ...args) {
    const result = spawnSync(process.execPath, [checker, '--json', ...args], {
      cwd: root,
      encoding: 'utf8',
      env: { ...process.env, SOURCE_CONVENTIONS_BASE: base },
    })
    assert.ifError(result.error)
    assert.equal(result.stderr, '')
    return { status: result.status, ...JSON.parse(result.stdout) }
  }
  return { write, check, root }
}

test('counts physical lines and blocks a new source file above 800', (t) => {
  const { write, check } = fixture(t)
  write(source, '// sample\r\n'.repeat(800))
  assert.equal(check('', '--line-budget-only').status, 0)
  write(source, '// sample\r\n'.repeat(800) + '// no trailing newline')
  const report = check('', '--line-budget-only')
  assert.equal(report.status, 1)
  assert.match(report.results.find(result => result.rule === 'line-budget').detail, /801.*800/)
})

test('blocks regrowth after a source shrinks on the target branch', (t) => {
  const { root, write, check } = fixture(t)
  const capFile = 'tools/verify/line-budget-allow.txt'
  const writeCap = (cap) => write(capFile, `# format: line-budget-v1\n${cap}\t${source}\n`)
  writeCap(810)
  write(source, '// sample\n'.repeat(805))
  const git = (...args) => execFileSync('git', args, { cwd: root, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })
  git('init', '-q')
  git('add', '.')
  git('-c', 'user.name=CI Fixture', '-c', 'user.email=ci@example.invalid', '-c', 'commit.gpgsign=false', '-c', 'core.hooksPath=.', 'commit', '-qm', 'Base')
  const base = git('rev-parse', 'HEAD').trim()
  assert.equal(check(base, '--line-budget-only').status, 0)
  writeCap(811)
  write(source, '// sample\n'.repeat(806))
  const report = check(base, '--line-budget-only')
  assert.equal(report.status, 1)
  assert.match(report.results.find(result => result.rule === 'line-budget').detail, /806.*805/)
})

test('allows an existing oversized file only up to its recorded limit', (t) => {
  const { write, check } = fixture(t)
  write('tools/verify/line-budget-allow.txt', `# existing source\n810\t${source}\n`)
  write(source, '// sample\n'.repeat(810))
  assert.equal(check('', '--line-budget-only').status, 0)
  write(source, '// sample\n'.repeat(811))
  assert.equal(check('', '--line-budget-only').status, 1)
})

test('reports a missing or empty test at the declared path for a critical source', (t) => {
  const { write, check } = fixture(t)
  const testPath = 'app/src/test/java/sample/ExampleTest.kt'
  write(source, 'class Example')
  write('tools/verify/critical-tests.txt', `${source}\t${testPath}\n`)
  write('app/src/test/java/elsewhere/ExampleTest.kt', '@Test fun usesExample() {}\n')
  let report = check()
  assert.equal(report.status, 1)
  assert.match(report.results.find(result => result.rule === 'critical-test').detail, /ExampleTest\.kt/)
  write(testPath, '// @Test fun fake() {}\n')
  report = check()
  assert.equal(report.status, 1)
  write(testPath, '@Test\nfun usesExample() { Example() }\n')
  assert.equal(check().status, 0)
})
