import { test } from 'node:test'
import assert from 'node:assert/strict'
import { parseInstrumentation } from './instrumentation-result.mjs'

function event(name, code, start = true) {
  const fields = `INSTRUMENTATION_STATUS: class=org.example.Synthetic\nINSTRUMENTATION_STATUS: test=${name}\n`
  return (start ? fields + 'INSTRUMENTATION_STATUS_CODE: 1\n' : '') + fields + `INSTRUMENTATION_STATUS_CODE: ${code}\n`
}
function finish(body, summary = 'OK (1 test)', terminal = 'INSTRUMENTATION_CODE: -1') {
  return `${body}INSTRUMENTATION_RESULT: stream=\n${summary}\n${terminal}\n`
}
test('real status zero plus one complete OK is a pass', () => {
  const result = parseInstrumentation(finish(event('works', 0)), 0)
  assert.equal(result.status, 'PASS'); assert.equal(result.passed, 1); assert.equal(result.skipped, 0)
})
test('failures, errors, crashes and nonzero shell exit cannot be hidden by OK', () => {
  for (const [log, exit] of [
    [finish(event('fails', -2), 'FAILURES!!!\nOK (1 test)'), 0],
    [finish(event('errors', -1), 'OK (1 test)'), 0],
    [finish(event('works', 0), 'INSTRUMENTATION_FAILED: crash\nOK (1 test)'), 0],
    [finish(event('works', 0)), 1],
  ]) assert.equal(parseInstrumentation(log, exit).status, 'FAIL')
})
test('assumptions and ignored tests are reported, not counted as successful', () => {
  const log = finish(event('works', 0) + event('assumed', -4) + event('ignored', -3, false), 'OK (2 tests)')
  const result = parseInstrumentation(log, 0)
  assert.equal(result.status, 'WARN'); assert.equal(result.passed, 1); assert.equal(result.skipped, 2)
  assert.deepEqual(result.skippedTests, [
    'org.example.Synthetic#assumed (assumption)', 'org.example.Synthetic#ignored (ignored)',
  ])
})
test('all skipped, no summary, no terminal, incomplete start, and contradictory summary fail', () => {
  const cases = [
    finish(event('assumed', -4)),
    finish(event('ignored', -3, false)),
    finish(event('works', 0), 'no summary'),
    finish(event('works', 0), 'OK (1 test)', ''),
    finish(event('works', 0) + 'INSTRUMENTATION_STATUS_CODE: 1\n'),
    finish(event('works', 0), 'OK (3 tests)'),
  ]
  for (const log of cases) assert.equal(parseInstrumentation(log, 0).status, 'FAIL')
})
test('CRLF logs and final instrumentation -1 success remain supported', () => {
  const result = parseInstrumentation(finish(event('works', 0)).replace(/\n/g, '\r\n'), 0)
  assert.equal(result.status, 'PASS')
})
test('terminal must follow the completed events and final summary', () => {
  const log = `INSTRUMENTATION_CODE: -1\n${event('works', 0)}OK (1 test)\n`
  assert.equal(parseInstrumentation(log, 0).status, 'FAIL')
})
