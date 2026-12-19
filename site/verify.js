document.addEventListener('click',async e=>{
  const b=e.target.closest('[data-copy]');
  if(!b)return;
  try{await navigator.clipboard.writeText(b.dataset.copy);b.textContent='已复制 ✓'}
  catch{b.textContent='请长按上方文字复制'}
  setTimeout(()=>b.textContent='复制 SHA-256',2500);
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
        a.firstChild.textContent = '四路加速下载 '
        document.querySelector('#speed').textContent =
          '并行获取并校验每个分段。若浏览器无法保存，请选用下方直链。'
      } else if (a.hasAttribute('data-parallel')) {
        if (!a.firstChild.textContent.includes('加速')) a.firstChild.textContent = a.firstChild.textContent.trim() + ' · 加速 '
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
