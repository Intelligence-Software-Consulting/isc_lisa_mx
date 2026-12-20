// LISA Mx · panel de administración. Entra con Microsoft (Entra ID de ISC); los datos vienen de /api/admin/summary (rol admin).
// Sin servidor (vista previa local) o con ?demo=1 muestra datos de ejemplo.
{
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const qs = new URLSearchParams(location.search);
  const nf = new Intl.NumberFormat('es-MX');
  const mxn = new Intl.NumberFormat('es-MX', { style: 'currency', currency: 'MXN', maximumFractionDigits: 0 });
  const df = new Intl.DateTimeFormat('es-MX', { day: 'numeric', month: 'short', timeZone: 'UTC' });
  const n = v => nf.format(v || 0);
  const dt = iso => df.format(new Date(iso + 'T00:00:00Z')).replace('.', '');
  const bytes = b => {
    if (b == null) return '—';
    const u = ['B', 'KB', 'MB', 'GB', 'TB']; let i = 0; let v = b;
    while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
    return `${v >= 100 || i === 0 ? Math.round(v) : v.toFixed(1)} ${u[i]}`;
  };
  const pct = (a, b) => (b ? Math.round((a / b) * 100) + ' %' : '—');
  const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  let days = 30, demo = false;

  const show = id => ['gate-loading', 'gate-login', 'gate-denied', 'dash'].forEach(x => { $('#' + x).hidden = x !== id; });

  // ---------- Piezas ----------
  const kpi = (label, value, sub = '') => `<div class="kpi"><small>${esc(label)}</small><b>${esc(value)}</b>${sub ? `<span>${esc(sub)}</span>` : ''}</div>`;
  const mini = (label, value) => `<div><small>${esc(label)}</small><b>${esc(value)}</b></div>`;

  function rank(el, rows, fmt = n) {
    const max = Math.max(1, ...rows.map(r => r.count));
    el.innerHTML = rows.length
      ? rows.map(r => `<li><span title="${esc(r.key)}">${esc(r.key)}</span><b>${fmt(r.count)}</b><i style="--w:${(r.count / max) * 100}%"></i></li>`).join('')
      : '<li><span class="empty">Sin datos todavía</span></li>';
  }

  function funnel(el, steps) {
    const first = steps[0]?.value || 0;
    const max = Math.max(1, ...steps.map(s => s.value));
    el.innerHTML = steps.map((s, i) => {
      const prev = i ? steps[i - 1].value : null;
      const note = i ? `${pct(s.value, prev)} del paso anterior · ${pct(s.value, first)} del inicio` : 'Inicio del embudo';
      return `<div class="fstep"><small><span>${esc(s.label)}</span><b>${n(s.value)}</b></small><div class="fbar"><i style="--w:${(s.value / max) * 100}%"></i></div><em>${note}</em></div>`;
    }).join('');
  }

  // Línea de una sola serie con área, cuadrícula discreta, cursor y tabla accesible.
  function line(el, title, rows, key, fmt = n) {
    // Dibuja a tamaño real (sin escalar el SVG) para que el texto mida siempre lo mismo.
    const W = Math.max(300, el.clientWidth - 36), H = W < 520 ? 180 : 220, L = 60, R = 14, T = 14, B = 26;
    const vals = rows.map(r => r[key] || 0);
    const niceMax = v => { if (v <= 4) return 4; const p = 10 ** Math.floor(Math.log10(v)); const m = [1, 2, 2.5, 5, 10].find(m => m * p >= v); return m * p; };
    const peak = Math.max(...vals, 0);
    let unit = 1;
    if (fmt === bytes) while (peak / unit >= 1024) unit *= 1024;
    const max = niceMax(peak / unit) * unit;
    const x = i => L + (rows.length < 2 ? 0 : (i * (W - L - R)) / (rows.length - 1));
    const y = v => T + (H - T - B) * (1 - v / max);
    const pts = vals.map((v, i) => `${x(i).toFixed(1)},${y(v).toFixed(1)}`);
    const ticks = [0, 0.25, 0.5, 0.75, 1].map(f => f * max);
    const every = Math.max(1, Math.ceil(rows.length / Math.max(3, Math.floor(W / 110))));
    el.innerHTML = `<h3>${esc(title)}</h3>
      <svg viewBox="0 0 ${W} ${H}" width="${W}" height="${H}" role="img" aria-label="${esc(title)}">
        ${ticks.map(t => `<line class="${t ? 'grid' : 'base'}" x1="${L}" x2="${W - R}" y1="${y(t)}" y2="${y(t)}"/><text class="ax" x="${L - 8}" y="${y(t) + 4}" text-anchor="end">${esc(fmt(t))}</text>`).join('')}
        ${rows.map((r, i) => (i % every === 0 || i === rows.length - 1) && !(i !== rows.length - 1 && rows.length - 1 - i < every / 2) ? `<text class="ax" x="${x(i)}" y="${H - 6}" text-anchor="middle">${esc(dt(r.date))}</text>` : '').join('')}
        <path class="ar" d="M${x(0)},${y(0)} L${pts.join(' L')} L${x(rows.length - 1)},${y(0)} Z"/>
        <polyline class="ln" points="${pts.join(' ')}"/>
        <line class="xh" y1="${T}" y2="${H - B}" visibility="hidden"/>
        <circle class="dot" r="5" visibility="hidden"/>
        <rect x="${L}" y="0" width="${W - L - R}" height="${H}" fill="transparent"/>
      </svg>
      <details><summary>Ver tabla</summary><div class="tw"><table><thead><tr><th>Día</th><th>${esc(title)}</th></tr></thead><tbody>${rows.map(r => `<tr><td>${esc(dt(r.date))}</td><td>${esc(fmt(r[key] || 0))}</td></tr>`).join('')}</tbody></table></div></details>`;
    const svg = $('svg', el), xh = $('.xh', el), dot = $('.dot', el), tip = $('#tip');
    const move = ev => {
      const box = svg.getBoundingClientRect();
      const sx = ((ev.clientX - box.left) / box.width) * W;
      const i = Math.max(0, Math.min(rows.length - 1, Math.round(((sx - L) / (W - L - R)) * (rows.length - 1))));
      xh.setAttribute('x1', x(i)); xh.setAttribute('x2', x(i)); xh.setAttribute('visibility', 'visible');
      dot.setAttribute('cx', x(i)); dot.setAttribute('cy', y(vals[i])); dot.setAttribute('visibility', 'visible');
      tip.innerHTML = `${esc(dt(rows[i].date))}<br><b>${esc(fmt(vals[i]))}</b> ${esc(title.toLowerCase())}`;
      tip.hidden = false;
      const px = box.left + (x(i) / W) * box.width;
      tip.style.left = Math.min(innerWidth - tip.offsetWidth - 8, Math.max(8, px - tip.offsetWidth / 2)) + 'px';
      tip.style.top = box.top + (y(vals[i]) / H) * box.height - tip.offsetHeight - 12 + 'px';
    };
    const out = () => { xh.setAttribute('visibility', 'hidden'); dot.setAttribute('visibility', 'hidden'); tip.hidden = true; };
    svg.addEventListener('pointermove', move);
    svg.addEventListener('pointerleave', out);
    el._draw = () => line(el, title, rows, key, fmt);
  }
  let rt;
  addEventListener('resize', () => { clearTimeout(rt); rt = setTimeout(() => $$('.chart').forEach(c => c._draw?.()), 150); });

  // ---------- Pintar ----------
  function render(d) {
    const t = d.traffic, dl = d.downloads, s = d.signers, sup = d.support, c = d.clips;
    const signersDone = s.funnel.at(-1).value;
    $('#kpis').innerHTML = [
      kpi('Visitantes únicos', n(t.visitors), `${n(t.pageViews)} páginas vistas`),
      kpi('Clics en descargar', n(dl.ios + dl.android), `iOS ${n(dl.ios)} · Android ${n(dl.android)}`),
      kpi('Signantes registrados', n(s.total), `${n(signersDone)} nuevos en el periodo`),
      kpi('Recaudado', mxn.format(sup.raisedMxn), sup.paymentsLive ? `${n(sup.payments)} pagos` : 'Pagos simulados'),
      kpi('Clips en la nube', n(c.accepted), `${bytes(c.storageBytes ?? c.bytes)} · +${n(c.newInRange)} en el periodo`),
    ].join('');

    line($('#c-visitors'), 'Visitantes únicos', t.daily, 'visitors');
    rank($('#l-pages'), t.pages);
    rank($('#l-refs'), t.referrers.length ? t.referrers : t.campaigns);
    rank($('#l-devices'), t.devices);

    const apple = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M16.4 12.6c0-2.4 2-3.5 2-3.6-1.1-1.6-2.8-1.8-3.4-1.8-1.4-.1-2.8.9-3.5.9s-1.8-.9-3-.8c-1.5 0-3 .9-3.8 2.3-1.6 2.8-.4 7 1.2 9.3.8 1.1 1.7 2.4 2.9 2.3 1.2 0 1.6-.7 3-.7s1.8.7 3 .7c1.3 0 2.1-1.1 2.8-2.3.9-1.3 1.3-2.6 1.3-2.6s-2.5-1-2.5-3.7zM14.2 5.6c.6-.8 1.1-1.9 1-3-.9 0-2.1.6-2.7 1.4-.6.7-1.1 1.8-1 2.9 1 .1 2.1-.5 2.7-1.3z"/></svg>';
    const play = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 2.5v19c0 .4.4.6.7.4L15 12 4.7 2.1c-.3-.2-.7 0-.7.4zm12.3 8.2L6.6 3.6l9.9 6zm0 2.6-9.7 7.1 9.9-6zm1.4-.9 2.9-1.7c.5-.3.5-1 0-1.3l-2.9-1.7L15.8 12z"/></svg>';
    $('#dl').innerHTML = `
      <div class="card dlc">${apple}<div><small class="muted">App Store (iOS)</small><b>${n(dl.ios)}</b></div></div>
      <div class="card dlc">${play}<div><small class="muted">Google Play (Android)</small><b>${n(dl.android)}</b></div></div>
      <p class="small">${n(dl.visitors)} personas distintas hicieron clic en alguna tienda.</p>`;

    funnel($('#f-sig'), s.funnel);
    $('#sig-status').innerHTML = mini('Activos', n(s.active)) + mini('Ya grabaron clips', n(s.recording)) + mini('En revisión', n(s.pending)) + mini('Retiraron su participación', n(s.revoked));
    rank($('#l-states'), s.byState);
    line($('#c-signers'), 'Signantes registrados (acumulado)', s.cumulative, 'count');

    $('#pay-tag').textContent = sup.paymentsLive ? 'En vivo' : 'Simulado';
    $('#pay-note').textContent = sup.paymentsLive
      ? 'Pagos confirmados por la pasarela web y por las compras dentro de la app.'
      : 'Los pagos todavía no cobran: el botón "Aportar" abre un aviso y el registro guarda el monto de interés. "Recaudado" se llenará cuando conectemos la pasarela y StoreKit.';
    funnel($('#f-sup'), sup.funnel);
    $('#sup-money').innerHTML = mini('Recaudado (total)', mxn.format(sup.raisedMxn)) + mini('En el periodo', mxn.format(sup.raisedInRangeMxn))
      + mini('Monto de interés registrado', mxn.format(sup.pledgedMxn)) + mini('Personas que apoyan', n(sup.supporters));
    rank($('#l-amounts'), sup.amounts.map(a => ({ ...a, key: a.key === 'otro' ? 'Otro monto' : `$${a.key} MXN` })));

    $('#clip-stats').innerHTML = mini('Clips aceptados', n(c.accepted)) + mini('Espacio de clips', bytes(c.bytes))
      + mini('Espacio real del contenedor', bytes(c.storageBytes)) + mini('Signantes con clips', n(c.signers))
      + mini('Rechazados', n(c.rejected)) + mini('Subidas sin terminar', n(c.abandoned));
    line($('#c-clips'), 'Clips (acumulado)', c.cumulative, 'count');
    line($('#c-bytes'), 'Espacio (acumulado)', c.cumulative, 'bytes', bytes);
    $('#lbl-stats').innerHTML = mini('Palabras en la meta (10 signantes)', `${n(c.labels.complete)} de ${n(c.labels.total)}`)
      + mini('Palabras con aportes de la comunidad', n(c.labels.withCommunity)) + mini('Signantes promedio por palabra', String(c.labels.avgSigners))
      + mini('Tomas de palabras propuestas', n(c.suggestions));
    rank($('#l-labels'), c.topLabels.map(l => ({ key: `${l.label.replace(/_/g, ' ')} · ${l.signers} signantes`, count: l.takes })));

    $('#foot').textContent = `Datos desde el ${dt(d.since)} · actualizado el ${new Date(d.generatedAt).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' })}. Los totales de signantes, apoyos y clips son históricos; embudos y visitas corresponden al periodo.`;
  }

  async function load() {
    $('#err').hidden = true;
    $$('.seg button').forEach(b => b.setAttribute('aria-pressed', String(+b.dataset.days === days)));
    if (demo) return render(sample(days));
    try {
      const r = await fetch(`/api/admin/summary?days=${days}`, { headers: { accept: 'application/json' }, redirect: 'manual' });
      if (r.status === 403 || r.type === 'opaqueredirect' || r.status === 401) {
        const msg = (await r.json().catch(() => ({}))).error;
        if (msg) $('#denied-t').textContent = msg + ' Pide a ISC que agregue tu correo en LISA_ADMIN_EMAILS.';
        show('gate-denied'); return;
      }
      if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || `Error ${r.status}`);
      render(await r.json());
    } catch (e) {
      $('#err').textContent = `No pudimos cargar las métricas: ${e.message}`;
      $('#err').hidden = false;
    }
  }

  $$('.seg button').forEach(b => b.addEventListener('click', () => { days = +b.dataset.days; load(); }));

  (async () => {
    let p = null;
    try {
      const r = await fetch('/.auth/me', { headers: { accept: 'application/json' } });
      if (!r.ok || !(r.headers.get('content-type') || '').includes('json')) throw 0;
      p = (await r.json()).clientPrincipal;
    } catch { demo = true; }
    if (qs.get('demo') === '1') demo = true;
    if (demo) {
      $('#demo-note').hidden = false; $('#who').hidden = false; $('#who-e').textContent = 'vista de ejemplo';
      show('dash'); return load();
    }
    if (!p) return show('gate-login');
    if (p.identityProvider !== 'aad') {
      $('#denied-t').textContent = 'Entraste con una cuenta de Google. El panel solo acepta cuentas Microsoft de ISC.';
      return show('gate-denied');
    }
    $('#who').hidden = false; $('#who-e').textContent = p.userDetails || '';
    show('dash'); load();
  })();

  // ---------- Datos de ejemplo (solo vista previa) ----------
  function sample(days) {
    let seed = 7; const rnd = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
    const today = new Date(); const day = i => new Date(today - (days - 1 - i) * 864e5).toISOString().slice(0, 10);
    const daily = Array.from({ length: days }, (_, i) => { const v = Math.round(40 + i * 1.6 + rnd() * 35 + (i % 7 === 5 ? 30 : 0)); return { date: day(i), views: Math.round(v * 1.7), visitors: v }; });
    const vis = daily.reduce((a, r) => a + r.visitors, 0);
    let cc = 40, cb = 40 * 6.2e6, sc = 5;
    const cum = daily.map((r, i) => { const k = Math.round(rnd() * 9 + i / 4); cc += k; cb += k * (5.5e6 + rnd() * 1.5e6); return { date: r.date, count: cc, bytes: cb }; });
    const scum = daily.map(r => { sc += rnd() < 0.35 ? 1 : 0; return { date: r.date, count: sc }; });
    const base = Math.round(vis * 0.06);
    return {
      generatedAt: new Date().toISOString(), days, since: day(0),
      traffic: { visitors: vis, pageViews: daily.reduce((a, r) => a + r.views, 0), daily,
        pages: [{ key: '/', count: Math.round(vis * 1.2) }, { key: '/registro.html', count: Math.round(vis * 0.18) }, { key: '/legal/privacidad.html', count: Math.round(vis * 0.04) }],
        referrers: [{ key: 'www.facebook.com', count: Math.round(vis * 0.22) }, { key: 'www.google.com', count: Math.round(vis * 0.14) }, { key: 'l.instagram.com', count: Math.round(vis * 0.08) }, { key: 'www.linkedin.com', count: Math.round(vis * 0.03) }],
        campaigns: [], devices: [{ key: 'móvil', count: Math.round(vis * 1.3) }, { key: 'escritorio', count: Math.round(vis * 0.5) }] },
      downloads: { ios: Math.round(vis * 0.07), android: Math.round(vis * 0.09), visitors: Math.round(vis * 0.13) },
      signers: { funnel: [{ label: 'Clic en "contribuir como signante"', value: base }, { label: 'Abrieron el registro como signante', value: Math.round(base * 0.8) }, { label: 'Entraron con Google', value: Math.round(base * 0.45) }, { label: 'Llegaron a los avisos', value: Math.round(base * 0.36) }, { label: 'Registro completo', value: sc - 5 }],
        total: sc, active: sc - 1, pending: 1, revoked: 1, recording: Math.round(sc * 0.6),
        byState: [{ key: 'Ciudad de México', count: Math.ceil(sc * 0.4) }, { key: 'Jalisco', count: Math.ceil(sc * 0.2) }, { key: 'Nuevo León', count: Math.ceil(sc * 0.15) }, { key: 'Puebla', count: Math.ceil(sc * 0.1) }], cumulative: scum },
      support: { paymentsLive: false, funnel: [{ label: 'Clic en "apoyar"', value: Math.round(vis * 0.04) }, { label: 'Clic en "Aportar"', value: Math.round(vis * 0.02) }, { label: 'Se registraron para apoyar', value: Math.round(vis * 0.004) }, { label: 'Aportaron (pago confirmado)', value: 0 }],
        amounts: [{ key: '50', count: 21 }, { key: '100', count: 12 }, { key: '20', count: 9 }, { key: 'otro', count: 3 }], supporters: 14, pledgedMxn: 980, raisedMxn: 0, raisedInRangeMxn: 0, payments: 0 },
      clips: { accepted: cc, bytes: cb, storageBytes: cb * 1.04, newInRange: cc - 40, rejected: 6, abandoned: 3, suggestions: 9, signers: Math.round(sc * 0.6), cumulative: cum,
        labels: { total: 150, complete: 0, withCommunity: 31, avgSigners: 1.4 },
        topLabels: [['hola', 18, 3], ['gracias', 15, 3], ['doctor', 12, 2], ['hospital', 12, 2], ['familia', 9, 2]].map(([label, takes, signers]) => ({ label, takes, signers })) },
    };
  }
}
