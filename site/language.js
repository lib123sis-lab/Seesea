// Ordinary links also work offline and without JavaScript.
(() => {
  const menu = document.querySelector('.languages')
  if (!menu) return
  const video = document.querySelector('video')
  const key = 'seesea-language'
  const handoff = 'seesea-video-handoff'
  const here = new URL(location.href)
  const current = document.documentElement.lang
  const links = Array.from(menu.querySelectorAll('a[lang]'))
  function updateAnchors() {
    for (const link of links) link.hash = location.hash
  }
  updateAnchors()
  addEventListener('hashchange', updateAnchors)
  document.addEventListener('click', event => {
    if (!menu.contains(event.target)) menu.open = false
  })
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && menu.open) {
      menu.open = false
      menu.querySelector('summary').focus()
    }
  })
  for (const link of links) link.addEventListener('click', event => {
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return
    menu.open = false
    try { localStorage.setItem(key, link.lang) } catch {}
    if (link.lang === current) { event.preventDefault(); return }
    if (!video || video.ended) return
    const state = { to: link.lang, time: video.currentTime, playing: !video.paused,
      muted: video.muted, volume: video.volume, speed: video.playbackRate, at: Date.now() }
    try { sessionStorage.setItem(handoff, JSON.stringify(state)) } catch {}
  })
  let language = here.searchParams.get('lang')
  if (language === 'zh') language = 'zh-CN'
  if (!language && here.pathname.endsWith('/')) {
    try { language = localStorage.getItem(key) } catch {}
  }
  const preferred = links.find(link => link.lang === language)
  if (preferred && language !== current) { location.replace(preferred.href); return }
  if (!video) return
  let state
  try {
    state = JSON.parse(sessionStorage.getItem(handoff))
    sessionStorage.removeItem(handoff)
  } catch {}
  if (!state || state.to !== current || Date.now() - state.at > 60000) return
  function resume() {
    video.muted = state.muted
    video.volume = state.volume
    video.playbackRate = state.speed
    video.currentTime = Math.min(video.duration, state.time)
    if (state.playing) video.play().catch(() => {})
  }
  if (video.readyState >= 1) resume()
  else video.addEventListener('loadedmetadata', resume, {once:true})
})()
