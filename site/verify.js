const labels = document.body.dataset
document.addEventListener('click',async e=>{
  const b=e.target.closest('button[data-copy]');
  if(!b)return;
  try{await navigator.clipboard.writeText(b.dataset.copy);b.textContent=labels.copied}
  catch{b.textContent=labels.copyFail}
  setTimeout(()=>b.textContent=labels.copyLabel,2500);
});

if ('serviceWorker' in navigator && window.isSecureContext && window.ReadableStream && crypto.subtle) {
  const sw = navigator.serviceWorker
  const enable = async () => {
    if (!sw.controller || !sw.controller.scriptURL.endsWith('/download-sw.js')) return
    const manifest = await (await fetch('parallel.json',{cache:'no-store'})).json()
    for (const a of document.querySelectorAll('a[data-apk], a[data-parallel]')) {
      const name = a.href.split('/').pop()
      if (!manifest[name]) continue
      a.href = 'parallel/'+name
      if (a.matches('.download[data-apk]')) {
        a.firstChild.textContent = labels.fastApk + ' '
        document.querySelector('#speed').textContent =
          labels.speed
      } else if (a.hasAttribute('data-parallel')) {
        if (!a.dataset.fast) {
          a.dataset.fast = '1'
          a.firstChild.textContent = a.firstChild.textContent.trim() + ' · ' + labels.fast + ' '
        }
      }
    }
  }
  sw.addEventListener('controllerchange',()=>enable().catch(()=>{}))
  sw.register('download-sw.js').then(enable).catch(()=>{})
}

function showMigration() {
  if (location.hash === '#migration') document.getElementById('migration').open = true
}
showMigration()
window.addEventListener('hashchange',showMigration)
