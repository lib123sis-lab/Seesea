import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { checkG64CandidateMenu } from './g64-menu-check.mjs'

const root = new URL('../../app/src/main/java/org/fcitx/fcitx5/android/input/candidates/horizontal/', import.meta.url)
const source = readFileSync(new URL('HorizontalCandidateComponent.kt', root), 'utf8')
const controller = readFileSync(new URL('CandidateSelectionController.kt', root), 'utf8')

test('current popup and native actions are guarded', () => {
  assert.deepEqual(checkG64CandidateMenu(source, controller), [])
})
for (const guard of ['revision != candidateRevision', 'request != menuRequest', 'gate.current(',
  'connection !== service.currentInputConnection', 'selection.forgetLocalCandidate(text)', 'PinnedCandidates.pinFirst(']) {
  test('reject popup without ' + guard, () => {
    assert.ok(checkG64CandidateMenu(source.replaceAll(guard, ''), controller).length)
  })
}
test('reject suppressing the popup on empty native actions', () => {
  const mutated = source.replace('val menu = CandidateWordPopup.create(', 'if (actions.isEmpty()) return; val menu = CandidateWordPopup.create(')
  assert.ok(checkG64CandidateMenu(mutated, controller).length)
})
for (const guard of ['getCandidateActions(ticket.index)', 'getCandidates(ticket.index, 1)',
  'if (!candidateTicketCurrent(ticket)) return@postFcitxJob', 'selectCandidateIfMatches(ticket.index, ticket.text, client, panel)']) {
  test('reject controller without ' + guard, () => {
    assert.ok(checkG64CandidateMenu(source, controller.replaceAll(guard, '')).length)
  })
}
