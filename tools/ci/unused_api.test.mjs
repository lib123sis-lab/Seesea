// SPDX-License-Identifier: LGPL-2.1-or-later
import assert from 'node:assert/strict'
import { execFileSync, spawnSync } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import test from 'node:test'

const script = fileURLToPath(new URL('../audit/dead-code.mjs', import.meta.url))
const source = 'app/src/main/java/sample/Example.kt'
const exceptions = 'tools/verify/unused-api-baseline.txt'

function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), 'unused-api-'))
  t.after(() => rmSync(root, { recursive: true, force: true }))
  function write(file, text) {
    const target = join(root, file)
    mkdirSync(dirname(target), { recursive: true })
    writeFileSync(target, text)
  }
  function check(base = '') {
    const run = spawnSync(process.execPath, [script, '--check-api'], {
      cwd: root,
      encoding: 'utf8',
      env: { ...process.env, SOURCE_CONVENTIONS_BASE: base },
    })
    assert.ifError(run.error)
    assert.equal(existsSync(join(root, 'docs/development-v058/CLEANUP-20261124.md')), false)
    return run
  }
  return { check, write, root }
}

test('blocks a declaration with no use beyond comments', (t) => {
  const { check, write } = fixture(t)
  write(source, 'internal fun abandonedApi() = 42\n/* nested /* abandonedApi */ abandonedApi */\n')
  const run = check()
  assert.equal(run.status, 1)
  assert.match(run.stdout, /Example\.kt:1.*abandonedApi/)
})

test('accepts direct, native and manifest uses', (t) => {
  const { check, write } = fixture(t)
  write(source, [
    'fun directlyUsed() = 1',
    'fun nativeCallback() = directlyUsed()',
    'class ManifestEntry',
    'val description = """',
    'fun embeddedExample() = 3',
    '"""',
    'fun printDescription() = println(description)',
    'fun useExample() = printDescription()',
    'val usedReference = ::useExample',
    'fun consumeExample() = usedReference()',
  ].join('\n'))
  write('app/src/main/AndroidManifest.xml', '<service android:name=".ManifestEntry" />')
  write('app/src/main/cpp/example.cpp', 'auto m = env->GetStaticMethodID(c, "nativeCallback", "()I");')
  write('app/src/androidTest/java/sample/ExampleTest.kt', 'class ExampleTest { fun test() = consumeExample() }')
  const run = check()
  assert.equal(run.status, 0, run.stdout)
})

test('a baseline exception names the exact file and API', (t) => {
  const { check, write } = fixture(t)
  write(source, 'fun legacyApi() = 1\nfun newlyUnused() = 2\n')
  write(exceptions, `${source}\tfun\tlegacyApi\n`)
  const run = check()
  assert.equal(run.status, 1)
  assert.match(run.stdout, /newlyUnused/)
  assert.doesNotMatch(run.stdout, /legacyApi/)
})

test('removing the last call from an existing API cannot be hidden by a new baseline entry', (t) => {
  const { check, write, root } = fixture(t)
  const git = (...args) => execFileSync('git', args, { cwd: root, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })
  write(source, 'fun previouslyUsed() = 1\n')
  const caller = 'app/src/test/java/sample/ExampleTest.kt'
  write(caller, 'fun exampleTest() = previouslyUsed()\n')
  write(exceptions, '# Existing exceptions\n')
  git('init', '-q')
  git('add', '.')
  git('-c', 'user.name=CI Fixture', '-c', 'user.email=ci@example.invalid', '-c', 'commit.gpgsign=false', '-c', 'core.hooksPath=.', 'commit', '-qm', 'Base')
  const base = git('rev-parse', 'HEAD').trim()
  assert.equal(check(base).status, 0)
  write(caller, '// last call removed\n')
  const missing = check(base)
  assert.equal(missing.status, 1)
  assert.match(missing.stdout, /Example\.kt:1.*previouslyUsed/)
  write(exceptions, `${source}\tfun\tpreviouslyUsed\n`)
  const hidden = check(base)
  assert.equal(hidden.status, 1)
  assert.match(hidden.stdout, /new baseline entry.*previouslyUsed/)
})
