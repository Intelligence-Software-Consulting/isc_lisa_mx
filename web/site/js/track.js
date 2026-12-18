// LISA Mx · medición propia y anónima (sin cookies, sin terceros). Ver api/src/functions/events.js.
{
  const send = (name, props = {}) => {
    try {
      const body = JSON.stringify({ name, props });
      if (!navigator.sendBeacon?.('/api/events', new Blob([body], { type: 'text/plain' })))
        fetch('/api/events', { method: 'POST', body, keepalive: true, headers: { 'content-type': 'text/plain' } }).catch(() => {});
    } catch {}
  };
  window.lisaTrack = send;

  const qs = new URLSearchParams(location.search);
  const ref = document.referrer && !document.referrer.startsWith(location.origin) ? document.referrer : '';
  send('page_view', { path: location.pathname, ref, utm: qs.get('utm_source') || '', ruta: qs.get('ruta') || '' });

  // Clics clave, detectados por destino para no tener que marcar cada botón.
  const place = el => {
    const box = el.closest('section,header,footer,nav,dialog');
    return box ? (box.id || box.className.split(' ')[0] || box.tagName.toLowerCase()) : '';
  };
  document.addEventListener('click', ev => {
    const el = ev.target.closest('a,button');
    if (!el) return;
    const href = el.getAttribute('href') || '';
    const where = el.dataset.place || place(el);
    if (el.classList.contains('store')) return send('store_click', { store: el.dataset.store, place: where });
    if (el.id === 'pay') return send('donate_click', { amount: document.querySelector('.tier[aria-pressed="true"]')?.dataset.amt || '', place: where });
    if (/registro\.html\?ruta=(signante|ambos)/.test(href)) return send('signer_cta', { place: where });
    if (href === '#apoya' || /registro\.html\?ruta=apoyo/.test(href)) return send('support_cta', { place: where });
  }, { capture: true });
}
