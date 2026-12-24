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

  // Aportaciones. Si la API dice que ya se cobra, el botón abre la página de pago de Stripe; si no, ofrece el registro.
  // Con llaves de prueba en Azure, el pago simulado solo aparece en /?pagos=prueba#apoya.
  const pay = $('#pay');
  if (pay) {
    const qs = new URLSearchParams(location.search);
    const other = $('#otro'), input = $('#otro-monto'), msg = $('#pay-msg');
    let choice = '49', online = false, test = false;
    const say = text => { msg.textContent = text; msg.hidden = !text; };
    const amount = () => choice === 'otro' ? Number(input.value) : Number(choice);
    const label = () => {
      const n = amount();
      pay.textContent = n > 0 ? `Aportar $${n.toLocaleString('es-MX')} MXN` : 'Aportar';
    };
    $$('.tier').forEach(t => t.addEventListener('click', () => {
      $$('.tier').forEach(x => x.setAttribute('aria-pressed', String(x === t)));
      choice = t.dataset.amt;
      other.hidden = choice !== 'otro';
      say(''); label();
      if (choice === 'otro') input.focus();
    }));
    input.addEventListener('input', () => { say(''); label(); });
    input.addEventListener('keydown', e => { if (e.key === 'Enter') pay.click(); });

    const ready = fetch('/api/donations/status').then(r => r.ok ? r.json() : {}).catch(() => ({})).then(s => {
      test = s.test === true && qs.get('pagos') === 'prueba';
      online = s.live === true || test;
      $$('.pay-on').forEach(e => { e.hidden = !online; });
      $$('.pay-off').forEach(e => { e.hidden = online; });
    });

    pay.addEventListener('click', async () => {
      const n = amount();
      if (!Number.isInteger(n) || n < 19 || n > 50000) { say('Escribe un monto entre $19 y $50,000 MXN, sin centavos.'); input.focus(); return; }
      pay.disabled = true; say('');
      await ready;
      if (!online) {
        pay.disabled = false;
        open('Los pagos en línea abren pronto',
          'Estamos preparando un pago seguro a nombre de Intelligence Software Consulting. Regístrate para apoyar y te avisamos en cuanto esté listo; guardaremos el monto que elegiste.',
          'Registrarme para apoyar', 'registro.html?ruta=apoyo&monto=' + encodeURIComponent(choice));
        return;
      }
      pay.textContent = 'Abriendo el pago…';
      try {
        const r = await fetch('/api/donations/checkout', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ amount: n, test }) });
        const d = await r.json();
        if (!r.ok) throw new Error(d.error);
        location.href = d.url;
      } catch (e) {
        say(e instanceof TypeError || !e.message ? 'No pudimos abrir el pago. Revisa tu conexión e intenta de nuevo.' : e.message);
        pay.disabled = false; label();
      }
    });
    // Al volver con «atrás» desde Stripe el navegador puede restaurar la página con el botón desactivado.
    addEventListener('pageshow', e => { if (e.persisted) { pay.disabled = false; label(); } });

    const back = qs.get('apoyo');
    if (back === 'gracias') say('¡Gracias por apoyar a LISA Mx! Si elegiste efectivo o transferencia, tu apoyo se registra cuando completes el pago.');
    if (back === 'cancelado') say('No se hizo ningún cobro. Puedes intentarlo de nuevo cuando quieras.');
  }
}
