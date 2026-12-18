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

  // Diálogo "muy pronto" (tiendas y pagos simulados).
  const dlg = $('#soon');
  const open = (title, text, cta, href) => {
    $('#soon-t').textContent = title;
    $('#soon-p').textContent = text;
    $('#soon-cta').textContent = cta;
    $('#soon-cta').href = href;
    if (dlg?.showModal) dlg.showModal(); else location.href = href;
  };
  $('#soon-x')?.addEventListener('click', () => dlg.close());
  $$('.store').forEach(b => b.addEventListener('click', () =>
    open('Muy pronto en ' + b.dataset.store,
      'LISA Mx todavía no está publicada en las tiendas. Regístrate y te avisamos el día del lanzamiento.',
      'Avísenme', 'registro.html?ruta=apoyo')));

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
