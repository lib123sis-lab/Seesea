// The G64 contract checks source structure; execute g64_menu_host.mjs for the Kotlin branch behavior.
export function checkG64CandidateMenu(source) {
  source = source.replace(/\r\n/g, '\n')
  const errors = []
  const menuStart = source.indexOf('fun showCandidateActionMenu(')
  const queryStart = source.indexOf('val actions = fcitx.runOnReady {', menuStart)
  const queryEnd = source.indexOf('// G64: the forget entry', queryStart)
  if (menuStart < 0 || queryStart < 0 || queryEnd < 0) return ['G64 guarded native action query not found']
  const query = source.slice(queryStart, queryEnd)
  if (!/if\s*\(\s*!candidateTicketCurrent\(ticket\)\s*\|\|\s*getCandidates\(idx,\s*1\)\.firstOrNull\(\)\s*!=\s*text\s*\)\s*null\s*else\s*getCandidateActions\(idx\)/.test(query) || !/}\s*\?:\s*return@launch/.test(query)) {
    errors.push('invalid candidate must return null before querying native actions')
  }
  if (/actions\s*\.\s*isEmpty\s*\(\s*\)/.test(query)) errors.push('empty native actions must not suppress the common menu')
  if (!/request\s*!=\s*menuRequest\s*\|\|\s*!candidateTicketCurrent\(ticket\)/.test(query)) errors.push('native action result requires current menu and ticket')
  const menuEnd = source.indexOf('presentCandidateMenus(', queryEnd)
  const menu = source.slice(queryEnd, menuEnd)
  if (menuEnd < 0 || !/canForget\s*=\s*true/.test(menu) || !/canCopy\s*=\s*true/.test(menu) || !/canPin\s*=\s*true/.test(menu)) {
    errors.push('valid native candidate must retain common pin, forget and copy actions')
  }
  const dispatchStart = source.indexOf('private fun dispatchCandidate(')
  const relocationStart = source.indexOf('if (getCandidates(ticket.index, 1).firstOrNull() != ticket.text) {', dispatchStart)
  const relocationEnd = source.indexOf('if (actionId != null && getCandidateActions', relocationStart)
  if (dispatchStart < 0 || relocationStart < 0 || relocationEnd < 0) return [...errors, 'candidate relocation branch not found']
  const relocation = source.slice(relocationStart, relocationEnd)
  const reject = relocation.indexOf('if (actionId != null) return@postFcitxJob tapOrDrop(')
  const select = relocation.indexOf('selectCandidateIfMatches(relocated, ticket.text, client, panel)')
  if (reject < 0 || select < 0 || reject >= select) errors.push('stale menu actions must drop before ordinary-tap relocation selects')
  return errors
}
