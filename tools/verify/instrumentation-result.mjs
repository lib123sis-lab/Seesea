#!/usr/bin/env node
// AndroidJUnitRunner -r output, not the Gradle JUnit XML format handled by count-tests.mjs.
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { resolve } from 'node:path'

export function parseInstrumentation(text, shellExit) {
  const lines = text.replace(/\r\n/g, '\n').split('\n')
  let passed = 0, failed = 0, ignored = 0, assumptions = 0, started = 0
  let fields = {}
  const skippedTests = []
  const issues = []
  const summaries = []
  const terminals = []
  let lastSummaryLine = -1, lastTerminalLine = -1, lastEventLine = -1
  const safeName = (value) => (value || 'unknown').replace(/[^A-Za-z0-9_.$#-]/g, '_').slice(0, 240)
  for (const [lineIndex, line] of lines.entries()) {
    const field = line.match(/^INSTRUMENTATION_STATUS: (class|test)=(.*)$/)
    if (field) fields[field[1]] = field[2]
    const event = line.match(/^INSTRUMENTATION_STATUS_CODE:\s*(-?\d+)\s*$/)
    if (event) {
      lastEventLine = lineIndex
      const value = Number(event[1])
      if (value === 1) started++
      else if (value === 0) passed++
      else if (value === -1 || value === -2) failed++
      else if (value === -3 || value === -4) {
        if (value === -3) ignored++; else assumptions++
        skippedTests.push(`${safeName(fields.class)}#${safeName(fields.test)} (${value === -3 ? 'ignored' : 'assumption'})`)
      } else issues.push(`unknown status code ${value}`)
      fields = {}
    }
    const summary = line.match(/^OK \(([1-9]\d*) tests?\)$/)
    if (summary) { summaries.push(Number(summary[1])); lastSummaryLine = lineIndex }
    const terminal = line.match(/^INSTRUMENTATION_CODE:\s*(-?\d+)\s*$/)
    if (terminal) { terminals.push(Number(terminal[1])); lastTerminalLine = lineIndex }
    if (/^(FAILURES!!!|INSTRUMENTATION_FAILED:|INSTRUMENTATION_RESULT: (?:shortMsg|longMsg)=)/.test(line)) issues.push('runner failure marker')
  }
  const skipped = ignored + assumptions
  if (shellExit !== 0) issues.push(`shell exit ${shellExit}`)
  if (failed > 0) issues.push(`${failed} test failure(s)`)
  if (terminals.length !== 1 || terminals[0] !== -1) issues.push('missing or unsuccessful instrumentation terminal')
  if (summaries.length !== 1) issues.push('missing or ambiguous positive OK summary')
  if (summaries.length === 1 && terminals.length === 1 &&
      (lastTerminalLine <= lastSummaryLine || lastSummaryLine <= lastEventLine)) issues.push('runner output is out of order')
  if (passed === 0) issues.push('no test completed successfully')
  if (started < passed + assumptions + failed || started > passed + assumptions + failed + ignored) issues.push('incomplete test events')
  // JUnit includes assumption failures in runCount, but ignored tests may be excluded.
  if (summaries.length === 1 && (summaries[0] < passed + assumptions || summaries[0] > passed + skipped)) {
    issues.push('summary disagrees with test events')
  }
  return { status: issues.length ? 'FAIL' : skipped ? 'WARN' : 'PASS', passed, failed, skipped, ignored, assumptions, skippedTests, issues }
}

if (process.argv[1] && resolve(process.argv[1]) === resolve(fileURLToPath(import.meta.url))) {
  if (process.argv.length !== 4 || !/^-?\d+$/.test(process.argv[3])) {
    console.error('usage: node instrumentation-result.mjs <log> <shell-exit>')
    process.exit(2)
  }
  try {
    const result = parseInstrumentation(readFileSync(process.argv[2], 'utf8'), Number(process.argv[3]))
    const names = result.skippedTests.slice(0, 20).join(', ')
    const extra = result.skippedTests.length > 20 ? `, +${result.skippedTests.length - 20} more` : ''
    const reason = result.issues.join('; ')
    console.log(`${result.status}\tpassed=${result.passed}, failed=${result.failed}, skipped=${result.skipped} (ignored=${result.ignored}, assumption=${result.assumptions})${names ? `; ${names}${extra}` : ''}${reason ? `; ${reason}` : ''}`)
    process.exitCode = result.status === 'FAIL' ? 1 : 0
  } catch (error) {
    console.error(`instrumentation report unavailable: ${error.message}`)
    process.exit(2)
  }
}
