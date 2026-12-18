import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { checkG64CandidateMenu } from './g64-menu-check.mjs'

const source = readFileSync(fileURLToPath(new URL('../../app/src/main/java/org/fcitx/fcitx5/android/input/candidates/horizontal/HorizontalCandidateComponent.kt', import.meta.url)), 'utf8').replace(/\r\n/g, '\n')

test('current production keeps guarded common menu and safe stale actions', () => {
  assert.deepEqual(checkG64CandidateMenu(source), [])
})
test('detects conflating stale candidate with empty native actions', () => {
  const mutated = source.replace('if (!candidateTicketCurrent(ticket) || getCandidates(idx, 1).firstOrNull() != text) null', 'if (!candidateTicketCurrent(ticket) || getCandidates(idx, 1).firstOrNull() != text) emptyArray()')
  assert.notEqual(mutated, source)
  assert.ok(checkG64CandidateMenu(mutated).length > 0)
})
test('detects unconditional empty-actions early return', () => {
  const mutated = source.replace('if (request != menuRequest || !candidateTicketCurrent(ticket)) return@launch', 'if (actions.isEmpty() || request != menuRequest || !candidateTicketCurrent(ticket)) return@launch')
  assert.notEqual(mutated, source)
  assert.ok(checkG64CandidateMenu(mutated).length > 0)
})
test('detects stale menu action falling through into candidate selection', () => {
  const mutated = source.replace('if (actionId != null) return@postFcitxJob tapOrDrop(actionId, actionText, ticket, "candidate-changed")', '')
  assert.notEqual(mutated, source)
  assert.ok(checkG64CandidateMenu(mutated).length > 0)
})
test('detects loss of ordinary-tap relocation', () => {
  const original = 'selectCandidateIfMatches(relocated, ticket.text, client, panel)'
  const mutated = source.replace(original, 'false')
  assert.notEqual(mutated, source)
  assert.ok(checkG64CandidateMenu(mutated).length > 0)
})
