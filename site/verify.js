document.addEventListener('click',async e=>{
  const b=e.target.closest('[data-copy]');
  if(!b)return;
  try{await navigator.clipboard.writeText(b.dataset.copy);b.textContent='已复制 ✓'}
  catch{b.textContent='请长按上方文字复制'}
  setTimeout(()=>b.textContent='复制 SHA-256',2500);
});
