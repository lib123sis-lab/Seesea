// The popup owns user actions. Engine selection and stale-action checks live in the controller.
export function checkG64CandidateMenu(source, controller) {
  const errors = []
  const start = source.indexOf('fun showCandidateActionMenu(')
  const popup = source.indexOf('CandidateWordPopup.create(', start)
  const end = source.indexOf('candidateActionMenu = menu', popup)
  if (start < 0 || popup < 0 || end < 0) return ['Candidate popup not found']
  const menu = source.slice(start, end)
  if (/getCandidateActions\(|actions\.isEmpty\(/.test(menu)) errors.push('The popup must be independent of native actions')
  const dispatch = menu.indexOf('if (pin)')
  if (dispatch < 0 || !menu.includes('PinnedCandidates.pinFirst(') || !menu.includes('selection.forgetLocalCandidate(text)'))
    errors.push('Missing pin or hide action')
  const guards = menu.slice(0, dispatch)
  for (const guard of ['gate.current(', 'request != menuRequest', 'revision != candidateRevision',
    'session != service.inputSessionId', 'movement != service.directEditGeneration',
    'connection !== service.currentInputConnection', 'code != pinCode()) return@create']) {
    if (!guards.includes(guard)) errors.push('Missing popup guard ' + guard)
  }
  const offset = controller.indexOf('private fun dispatchCandidate(')
  const select = controller.indexOf('selectCandidateIfMatches(ticket.index, ticket.text, client, panel)', offset)
  if (offset < 0 || select < 0) return [...errors, 'Ordinary taps must match text and composition']
  const before = controller.slice(offset, select)
  for (const guard of ['if (!candidateTicketCurrent(ticket)) return@postFcitxJob',
    'if (actionId != null && getCandidateActions(ticket.index).none { it.id == actionId && it.text == actionText }) return@postFcitxJob',
    'if (actionId != null && getCandidates(ticket.index, 1).firstOrNull() != ticket.text) return@postFcitxJob',
    'client != clientPreeditCached.toString()', 'panel != inputPanelCached.preedit.toString()', 'if (actionId == null) {']) {
    if (!before.includes(guard)) errors.push('Missing selection guard ' + guard)
  }
  return errors
}
