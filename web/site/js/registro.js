// LISA Mx · asistente de registro.
// Autenticación: Azure Static Web Apps con proveedor Google (/.auth/login/google, /.auth/me).
// Datos: POST /api/contributors (Azure Functions, carpeta api/). Sin servidor (vista previa local) funciona en modo demostración.
{
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const qs = new URLSearchParams(location.search);
  const KEY = 'lisa-registro';
  const CONSENT_VERSION = '2026-12-23'; // Debe coincidir con la versión publicada en legal/*.html y en api/src/shared/logic.js

  const ESTADOS = ['Aguascalientes', 'Baja California', 'Baja California Sur', 'Campeche', 'Chiapas', 'Chihuahua', 'Ciudad de México', 'Coahuila', 'Colima', 'Durango', 'Estado de México', 'Guanajuato', 'Guerrero', 'Hidalgo', 'Jalisco', 'Michoacán', 'Morelos', 'Nayarit', 'Nuevo León', 'Oaxaca', 'Puebla', 'Querétaro', 'Quintana Roo', 'San Luis Potosí', 'Sinaloa', 'Sonora', 'Tabasco', 'Tamaulipas', 'Tlaxcala', 'Veracruz', 'Yucatán', 'Zacatecas', 'Vivo fuera de México'];
  $('#estado').insertAdjacentHTML('beforeend', ESTADOS.map(e => `<option>${e}</option>`).join(''));

  const load = () => { try { return JSON.parse(sessionStorage.getItem(KEY)) || {}; } catch { return {}; } };
  const save = s => { try { sessionStorage.setItem(KEY, JSON.stringify(s)); } catch {} };
  const state = Object.assign({ ruta: qs.get('ruta') || 'signante', step: 1 }, load());
  if (qs.get('monto')) state.monto = qs.get('monto');
  let user = null, demo = false;
  // Medición anónima del embudo (js/track.js se carga con defer, después de este archivo).
  const track = (name, props) => window.lisaTrack ? window.lisaTrack(name, props) : addEventListener('DOMContentLoaded', () => window.lisaTrack?.(name, props));

  const form = $('#f');
  const isSign = () => state.ruta !== 'apoyo';
  const isMoney = () => state.ruta !== 'signante';

  function paint() {
    form.classList.toggle('is-sign', isSign());
    form.classList.toggle('is-money', isMoney());
    $$('.step').forEach(s => s.classList.toggle('on', +s.dataset.s === state.step));
    $$('#track li').forEach(li => {
      const n = +li.dataset.s;
      li.classList.toggle('on', n === state.step);
      li.classList.toggle('done', n < state.step);
    });
    $('#done-t').textContent = isSign() ? '¡Bienvenida, bienvenido a la comunidad!' : '¡Gracias por sumarte!';
    save(state);
  }
  const go = n => {
    if (n > state.step && n < 5) track('register_step', { step: String(n), ruta: state.ruta });
    state.step = n; paint(); scrollTo({ top: 0, behavior: 'smooth' });
    const h = $('.step.on h2'); if (h) { h.tabIndex = -1; h.focus({ preventScroll: true }); }
  };

  // Paso 1
  const radio = { signante: '#r-sign', apoyo: '#r-money', ambos: '#r-both' }[state.ruta] || '#r-sign';
  $(radio).checked = true;
  $$('input[name=ruta]').forEach(r => r.addEventListener('change', () => { state.ruta = r.value; paint(); }));
  // Un monto que ya no está en la lista (registros anteriores) pasa a «Otro monto».
  const setAmount = v => { const m = $('#monto'); m.value = v; if (m.selectedIndex < 0) m.value = 'otro'; };
  if (state.monto) setAmount(state.monto);

  // Paso 2: Google vía Static Web Apps
  const back = `/registro.html?ruta=${encodeURIComponent(state.ruta)}`;
  $('#g-login').addEventListener('click', e => {
    state.step = 3; save(state);
    e.currentTarget.href = `/.auth/login/google?post_login_redirect_uri=${encodeURIComponent(back)}`;
  });
  $('#demo-go').addEventListener('click', () => {
    user = { userDetails: 'persona@ejemplo.com', name: 'Persona de ejemplo' };
    fillUser(); go(3);
  });

  function fillUser() {
    $('#who-n').textContent = user?.name || 'Cuenta de Google';
    $('#who-e').textContent = user?.userDetails || '';
    if (user?.name && !$('#nombre').value) $('#nombre').value = user.name;
  }

  function fillProfile(p) {
    for (const k of ['nombre', 'estado', 'edad', 'relacion', 'anios', 'mano', 'comunidad']) if (p[k]) $('#' + k).value = p[k];
    if (p.monto) setAmount(p.monto);
  }

  async function whoAmI() {
    try {
      const r = await fetch('/.auth/me', { headers: { accept: 'application/json' } });
      if (!r.ok || !(r.headers.get('content-type') || '').includes('json')) throw 0;
      const { clientPrincipal: p } = await r.json();
      if (!p) return null;
      const claim = t => p.claims?.find(c => c.typ === t || c.typ?.endsWith('/' + t))?.val;
      return { ...p, name: claim('name') || claim('givenname') || '' };
    } catch { demo = true; return null; }
  }

  // Validación por paso
  const need = (cond, el, msg) => { if (!cond) { el.textContent = msg; throw msg; } };
  function check3() {
    const e = $('#err3'); e.textContent = '';
    need($('#nombre').value.trim().length >= 2, e, 'Escribe tu nombre.');
    need($('#estado').value, e, 'Elige el estado donde vives.');
    need($('#edad').value, e, 'Elige tu rango de edad.');
    if (isSign()) need($('#relacion').value, e, 'Cuéntanos tu relación con la LSM.');
    need($('#mayor').checked, e, 'Por ahora solo pueden participar personas mayores de 18 años.');
  }
  function check4() {
    const e = $('#err4'); e.textContent = '';
    need($('#c-priv').checked, e, 'Para continuar acepta el aviso de privacidad.');
    if (isSign()) {
      need($('#c-img').checked, e, 'Para grabar señas necesitamos tu consentimiento de uso de tus señas.');
      need($('#c-terms').checked, e, 'Para grabar señas acepta los términos de contribución.');
    }
  }

  $$('[data-next]').forEach(b => b.addEventListener('click', () => {
    try {
      if (state.step === 3) check3();
      if (state.step === 1 && user) return go(3);
      go(state.step + 1);
    } catch {}
  }));
  $$('[data-back]').forEach(b => b.addEventListener('click', () => go(Math.max(1, state.step - 1 - (state.step === 3 && user ? 1 : 0)))));

  form.addEventListener('submit', async ev => {
    ev.preventDefault();
    try { check4(); } catch { return; }
    const consents = [['privacy', '#c-priv'], ['image_training', '#c-img'], ['contribution_terms', '#c-terms'], ['public_credit', '#c-credit'], ['newsletter', '#c-news']]
      .map(([id, sel]) => ({ id, version: CONSENT_VERSION, granted: $(sel).checked }));
    const body = {
      ruta: state.ruta,
      perfil: {
        nombre: $('#nombre').value.trim(), estado: $('#estado').value, edad: $('#edad').value,
        relacion: isSign() ? $('#relacion').value : null, anios: isSign() ? $('#anios').value : null,
        mano: isSign() ? $('#mano').value : null, comunidad: isSign() ? $('#comunidad').value.trim() : null,
        monto: isMoney() ? $('#monto').value : null, mayorDeEdad: $('#mayor').checked,
      },
      consents,
    };
    const btn = $('#send'); btn.disabled = true; btn.textContent = 'Creando tu acceso…';
    try {
      let res;
      if (demo) res = { contributorCode: 'S-' + Math.random().toString(36).slice(2, 7).toUpperCase(), demo: true };
      else {
        const r = await fetch('/api/contributors', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
        if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || 'No pudimos crear tu acceso.');
        res = await r.json();
      }
      $('#code').textContent = res.contributorCode || '—';
      if (!res.demo) track('register_done', { ruta: state.ruta });
      try { sessionStorage.removeItem(KEY); } catch {}
      form.reset(); go(5);
    } catch (err) {
      $('#err4').textContent = err.message || 'Algo salió mal. Intenta de nuevo.';
    } finally { btn.disabled = false; btn.textContent = 'Crear mi acceso'; }
  });

  // Arranque
  (async () => {
    user = await whoAmI();
    $('#demo').hidden = !demo;
    if (user) {
      fillUser();
      try {
        const r = await fetch('/api/contributors/me');
        if (r.ok) {
          const me = await r.json();
          if (me?.contributorCode) {
            $('#code').textContent = me.contributorCode;
            const wantsSign = me.ruta === 'apoyo' && ['signante', 'ambos'].includes(qs.get('ruta'));
            if (me.needsConsent || wantsSign) {
              // Ya tiene cuenta: solo confirma sus datos y acepta la versión vigente del consentimiento.
              state.ruta = wantsSign ? 'ambos' : me.ruta;
              fillProfile(me.perfil || {});
              $('#renew').hidden = false;
              if (state.step !== 4) state.step = 3;
            } else { state.ruta = me.ruta || state.ruta; state.step = 5; }
          }
        }
      } catch {}
      if (state.step < 3) state.step = 3;
      if (state.step === 3) track('register_step', { step: '3', ruta: state.ruta });
    } else if (state.step > 2) state.step = demo ? state.step : 2;
    if (demo && state.step > 2 && !user) state.step = 2;
    paint();
  })();
}
