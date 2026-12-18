#!/usr/bin/env node
// SPDX-License-Identifier: LGPL-2.1-or-later
// Host-side conventions gate. Runs the same checks as .github/workflows/conventions.yml.
// Usage: node tools/ci/run_checks.mjs [--skip-python]
import { execFileSync, spawnSync } from 'node:child_process'
import { existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, join, resolve } from 'node:path'

const here = dirname(fileURLToPath(import.meta.url))
const root = resolve(here, '..', '..')
const skipPython = process.argv.includes('--skip-python')
let failed = 0

function run(name, command, args) {
    process.stdout.write(`==> ${name}\n`)
    try {
        execFileSync(command, args, { cwd: root, stdio: 'inherit' })
    } catch (error) {
        failed++
        process.stdout.write(`FAILED: ${name} (${error.status ?? error.message})\n`)
    }
}

run('source conventions (NKDEBUG / line budgets / bare File.writeText)', process.execPath, ['tools/ci/check_conventions.mjs'])
run('source conventions self-test', process.execPath, ['--test', 'tools/ci/check_conventions.test.mjs'])
run('unused API gate self-test', process.execPath, ['--test', 'tools/ci/unused_api.test.mjs'])
run('unused Kotlin APIs', process.execPath, ['tools/audit/dead-code.mjs', '--check-api'])
run('keyboard layout contracts', process.execPath, ['tools/contracts/check-layouts.mjs'])
run('asset descriptor', process.execPath, ['tools/contracts/check-descriptor.mjs'])
run('nine-key integrity gate self-test', process.execPath, ['--test', 'tools/ci/t9_gate.test.mjs'])
run('nine-key asset integrity and curated coverage (not regeneration)', process.execPath, ['tools/check-ninekey-assets.mjs', '--check'])
run('hotword v1 row contract self-test', process.execPath, ['--test', 'tools/hotword/row_contract.test.mjs'])
run('hotword bundled asset integrity', process.execPath, ['tools/hotword/verify_assets.mjs'])
run('gesture contract (UNI-6)', process.execPath, ['tools/contracts/check-gestures.mjs'])
run('theme token contract (PAT-4)', process.execPath, ['tools/contracts/check-theme-tokens.mjs'])
process.stdout.write('SKIP historical FCITXLAN1 contract: removed protocol; run current LocalSend JVM and Windows self-checks separately\n')

const pythonChecks = [
    ['locale family rule self-test', join(root, 'tools', 'i18n', 'test_check_locales.py'), ['tools/i18n/test_check_locales.py']],
    ['locale key parity', join(root, 'tools', 'i18n', 'check_locales.py'), ['tools/i18n/check_locales.py', '--strict']],
    ['settings search index', join(root, 'tools', 'i18n', 'check_search_aliases.py'), ['tools/i18n/check_search_aliases.py']]
]
function pythonInterpreter() {
    const candidates = process.platform === 'win32' ? ['python', 'py'] : ['python3', 'python']
    for (const candidate of candidates) {
        const probe = spawnSync(candidate, ['--version'], { stdio: 'ignore' })
        if (!probe.error && probe.status === 0) return candidate
    }
    return null
}

if (skipPython) {
    process.stdout.write('==> python locale checks: skipped (--skip-python)\n')
} else {
    const python = pythonInterpreter()
    for (const [name, script, args] of pythonChecks) {
        if (!existsSync(script)) {
            process.stdout.write(`==> ${name}: skipped (script missing)\n`)
            continue
        }
        if (!python) {
            process.stdout.write(`==> ${name}: skipped (no python; CI runs python3)\n`)
            continue
        }
        run(name, python, args)
    }
}

if (failed > 0) {
    process.stdout.write(`${failed} check(s) failed\n`)
    process.exit(1)
}
process.stdout.write('all host checks passed\n')
