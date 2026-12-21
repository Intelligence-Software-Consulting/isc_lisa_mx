// LISA Mx · comportamiento de la página de inicio (sin dependencias).
{
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;

  // Leyenda del teléfono simulado: recorre palabras del vocabulario real (labels.v1.json).
  const words = [['HOSPITAL', 94], ['DOCTOR', 91], ['AMBULANCIA', 93], ['DOLOR', 92], ['EMERGENCIA', 96], ['FARMACIA', 95], ['CITA', 93]];
  const w = $('#word'), c = $('#conf'), p = $('#pct');
  if (w && !calm) {
    let i = 0;
    setInterval(() => {
      i = (i + 1) % words.length;
      const [t, v] = words[i];
      w.textContent = t; p.textContent = v + ' %'; c.style.width = v + '%';
    }, 2400);
  }

  // Diálogo de tiendas y pagos.
  const dlg = $('#soon');
  const open = (title, text, cta, href) => {
    $('#soon-t').textContent = title;
    $('#soon-p').textContent = text;
    $('#soon-cta').textContent = cta;
    $('#soon-cta').href = href;
    if (dlg?.showModal) dlg.showModal(); else location.href = href;
  };
  $('#soon-x')?.addEventListener('click', () => dlg.close());
  // Enlaces de las tiendas: pega aquí la URL pública de cada ficha cuando la tengas.
  // Con URL, la insignia abre la tienda; sin URL, abre el registro para enviar el enlace después.
  const STORES = {
    'App Store': '',   // p. ej. https://apps.apple.com/mx/app/lisa-mx/id0000000000
    'Google Play': '', // p. ej. https://play.google.com/store/apps/details?id=com.iscmx.lisamx
  };
  $$('.store').forEach(b => b.addEventListener('click', () => {
    const url = STORES[b.dataset.store];
    if (url) { location.href = url; return; }
    open('Descarga LISA Mx en ' + b.dataset.store,
      'Regístrate y te enviamos el enlace de descarga a tu correo.',
      'Enviarme el enlace', 'registro.html?ruta=apoyo');
  }));

  // Selector de aportación.
  let amount = '50';
  const pay = $('#pay');
  $$('.tier').forEach(t => t.addEventListener('click', () => {
    $$('.tier').forEach(x => x.setAttribute('aria-pressed', String(x === t)));
    amount = t.dataset.amt;
    pay.textContent = amount === 'otro' ? 'Elegir otro monto' : `Aportar $${amount} MXN`;
  }));
  pay?.addEventListener('click', () =>
    open('Los pagos en línea abren pronto',
      'Estamos preparando un pago seguro a nombre de Intelligence Software Consulting. Regístrate para apoyar y te avisamos en cuanto esté listo; guardaremos el monto que elegiste.',
      'Registrarme para apoyar', 'registro.html?ruta=apoyo&monto=' + encodeURIComponent(amount)));
}
