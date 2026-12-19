// Four requests in flight, at most four verified chunks buffered. No APK caching.
const scope = self.registration.scope
self.addEventListener('install', e => e.waitUntil(self.skipWaiting()))
self.addEventListener('activate', e => e.waitUntil(self.clients.claim()))
self.addEventListener('fetch', e => {
  const url = new URL(e.request.url)
  if (e.request.method !== 'GET' || !url.href.startsWith(scope + 'parallel/')) return
  const name = url.pathname.split('/').pop()
  if (!/^[a-zA-Z0-9_.-]+\.(apk|zip|exe|jar)$/.test(name)) return
  e.respondWith(download(name, e.request.headers.get('range')))
})

async function download(name, range) {
  const response = await fetch(scope + 'parallel.json', {cache:'no-store'})
  const manifest = await response.json()
  const item = manifest[name]
  if (!item) return new Response('Version unavailable', {status:404})
  const {size, chunk, hashes, mirrors, url} = item
  const match = range && /^bytes=(\d+)-(\d*)$/.exec(range)
  const start = match ? Number(match[1]) : 0
  const end = match && match[2] ? Math.min(Number(match[2]), size - 1) : size - 1
  if ((range && !match) || start > end || start >= size)
    return new Response(null, {status:416, headers:{'Content-Range':'bytes */'+size}})
  const controllers = new Set()
  const cooldown = new Map()
  let closed = false
  const stop = () => { closed = true; for (const c of controllers) c.abort() }
  async function block(i) {
    const from = i * chunk, to = Math.min(size, from + chunk) - 1
    const routes = mirrors.map((_,j) => mirrors[(i+j)%mirrors.length])
    // Try healthy origins before retrying a stalled or invalid endpoint.
    const now = Date.now()
    routes.sort((a,b) => Number(cooldown.get(a)>now) - Number(cooldown.get(b)>now))
    for (const route of routes) {
      if (closed) break
      const c = new AbortController()
      controllers.add(c)
      let timer = setTimeout(() => c.abort(), 15000)
      let valid = false
      try {
        const res = await fetch(route + (route.endsWith("/assets/") ? name : url), {
          signal:c.signal, credentials:'omit', referrerPolicy:'no-referrer',
          headers:{Range:'bytes='+from+'-'+to}
        })
        if (res.status !== 206 || res.headers.get('content-range') !== 'bytes '+from+'-'+to+'/'+size) continue
        const reader = res.body.getReader(), data = new Uint8Array(to-from+1)
        let pos = 0
        for (;;) {
          const {done,value} = await reader.read()
          if (done) break
          clearTimeout(timer)
          timer = setTimeout(() => c.abort(), 15000)
          data.set(value,pos)
          pos += value.length
        }
        if (pos !== data.length) continue
        const digest = new Uint8Array(await crypto.subtle.digest('SHA-256',data))
        if (Array.from(digest,b=>b.toString(16).padStart(2,'0')).join('') !== hashes[i]) continue
        valid = true
        return data.subarray(Math.max(start-from,0),Math.min(end-from+1,data.length))
      } catch { /* retry only this range */ }
      finally {
        clearTimeout(timer)
        c.abort()
        controllers.delete(c)
        if (!valid) cooldown.set(route,Date.now()+120000)
      }
    }
    return null
  }
  let next = Math.floor(start/chunk)
  const queue = []
  function fill() {
    while (!closed && queue.length < 4 && next <= Math.floor(end/chunk)) queue.push(block(next++))
  }
  fill()
  const first = await queue[0]
  if (!first) { stop(); return Response.redirect(url,302) }
  const stream = new ReadableStream({
    async pull(controller) {
      const data = await queue.shift()
      if (closed) return
      if (!data) { stop(); controller.error(new Error('No verified range available')); return }
      controller.enqueue(data)
      fill()
      if (!queue.length) controller.close()
    },
    cancel:stop
  })
  const headers = {
    'Content-Type':name.endsWith('.apk') ? 'application/vnd.android.package-archive' : 'application/octet-stream',
    'Content-Disposition':'attachment; filename="'+name+'"',
    'Content-Length':String(end-start+1), 'Accept-Ranges':'bytes',
    'Cache-Control':'no-store', 'X-Content-Type-Options':'nosniff'
  }
  if (match) headers['Content-Range'] = 'bytes '+start+'-'+end+'/'+size
  return new Response(stream, {status:match ? 206 : 200, headers})
}
