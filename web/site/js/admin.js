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
      kpi('Tomas en la nube', n(c.accepted), `${bytes(c.storageBytes ?? c.bytes)} · +${n(c.newInRange)} en el periodo`),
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
    $('#sig-status').innerHTML = mini('Activos', n(s.active)) + mini('Ya grabaron tomas', n(s.recording)) + mini('En revisión', n(s.pending)) + mini('Retiraron su participación', n(s.revoked));
    rank($('#l-states'), s.byState);
    line($('#c-signers'), 'Signantes registrados (acumulado)', s.cumulative, 'count');

    $('#pay-tag').textContent = sup.paymentsLive ? 'En vivo' : 'Simulado';
    $('#pay-note').textContent = sup.paymentsLive
      ? 'Pagos confirmados de la página web. Los apoyos hechos en las apps se consultan en App Store Connect y Play Console.'
      : 'Los pagos todavía no cobran: el botón "Aportar" abre un aviso y el registro guarda el monto de interés. "Recaudado" se llenará al configurar las llaves de Stripe. Los apoyos de las apps se consultan en App Store Connect y Play Console.';
    funnel($('#f-sup'), sup.funnel);
    $('#sup-money').innerHTML = mini('Recaudado (total)', mxn.format(sup.raisedMxn)) + mini('En el periodo', mxn.format(sup.raisedInRangeMxn))
      + mini('Monto de interés registrado', mxn.format(sup.pledgedMxn)) + mini('Personas que apoyan', n(sup.supporters));
    rank($('#l-amounts'), sup.amounts.map(a => ({ ...a, key: a.key === 'otro' ? 'Otro monto' : `$${a.key} MXN` })));

    $('#clip-stats').innerHTML = mini('Tomas aceptadas', n(c.accepted)) + mini('Espacio de las tomas', bytes(c.bytes))
      + mini('Espacio real del contenedor', bytes(c.storageBytes)) + mini('Signantes con tomas', n(c.signers))
      + mini('Rechazadas', n(c.rejected)) + mini('Subidas sin terminar', n(c.abandoned));
    line($('#c-clips'), 'Tomas (acumulado)', c.cumulative, 'count');
    line($('#c-bytes'), 'Espacio (acumulado)', c.cumulative, 'bytes', bytes);
    $('#lbl-stats').innerHTML = mini('Palabras en la meta (10 signantes)', `${n(c.labels.complete)} de ${n(c.labels.total)}`)
      + mini('Palabras con aportes de la comunidad', n(c.labels.withCommunity)) + mini('Signantes promedio por palabra', String(c.labels.avgSigners))
      + mini('Tomas de palabras propuestas', n(c.suggestions));
    rank($('#l-labels'), c.topLabels.map(l => ({ key: `${l.label.replace(/_/g, ' ')} · ${l.signers} signantes`, count: l.takes })));

    $('#foot').textContent = `Datos desde el ${dt(d.since)} · actualizado el ${new Date(d.generatedAt).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' })}. Los totales de signantes, apoyos y tomas son históricos; embudos y visitas corresponden al periodo.`;
  }

  async function load() {
    $('#err').hidden = true;
    $$('.seg button[data-days]').forEach(b => b.setAttribute('aria-pressed', String(+b.dataset.days === days)));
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

  $$('.seg button[data-days]').forEach(b => b.addEventListener('click', () => { days = +b.dataset.days; load(); }));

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
      show('dash'); loadVoc(); loadCon(); return load();
    }
    if (!p) return show('gate-login');
    if (p.identityProvider !== 'aad') {
      $('#denied-t').textContent = 'Entraste con una cuenta de Google. El panel solo acepta cuentas Microsoft de ISC.';
      return show('gate-denied');
    }
    $('#who').hidden = false; $('#who-e').textContent = p.userDetails || '';
    show('dash'); load(); loadVoc(); loadCon();
  })();

  // ---------- Vocabulario propuesto por la comunidad ----------
  let voc = null, vocFilter = 'review', vocTarget = null, vocDemoRows = null;
  const dfull = iso => (iso ? new Date(iso).toLocaleDateString('es-MX', { day: 'numeric', month: 'short', year: 'numeric' }) : '—');
  const vocVisible = r => vocFilter === 'all' || (vocFilter === 'review' ? r.needsReview : r.status === vocFilter);

  function renderVoc() {
    const d = voc, rows = d.rows.filter(vocVisible);
    const review = d.rows.filter(r => r.needsReview).length;
    $('#voc-min').textContent = d.reviewMinProposers;
    $('#voc-stats').innerHTML = mini('Por revisar', n(review)) + mini('Aceptadas por la comunidad', n(d.accepted))
      + mini('Propuestas nuevas desde la última revisión', n(d.newSinceReview)) + mini('Última revisión', dfull(d.lastReviewAt));
    const max = Math.max(1, ...rows.map(r => r.proposers));
    const size = r => Math.round(15 + 31 * Math.sqrt((r.proposers || 1) / max));
    $('#voc-cloud').innerHTML = rows.length
      ? [...rows].sort((a, b) => a.word.localeCompare(b.word, 'es')).map(r => {
        const cls = r.status === 'accepted' ? 'ok' : r.status === 'rejected' && !r.needsReview ? 'no' : r.popular ? 'pop' : '';
        return `<button type="button" class="${cls}" data-slug="${esc(r.slug)}" style="font-size:${size(r)}px" aria-label="${esc(r.word)}: ${r.proposers} ${r.proposers === 1 ? 'persona' : 'personas'}">${esc(r.word)}</button>`;
      }).join('')
      : `<span class="empty">${vocFilter === 'review' ? 'No hay palabras por revisar. ¡Todo al día!' : 'Sin palabras en esta vista.'}</span>`;
    $('#voc-rows').innerHTML = rows.length ? rows.map(r => {
      const st = r.status === 'accepted' ? '<span class="st ok">En el catálogo</span>' : r.status === 'rejected' ? `<span class="st">Descartada${r.newSinceDecision ? ` · ${r.newSinceDecision} nuevas` : ''}</span>` : '';
      const acts = r.status === 'accepted'
        ? `<button class="btn btn-ghost btn-s" data-act="reject" data-slug="${esc(r.slug)}">Retirar</button>`
        : `<button class="btn btn-light btn-s" data-act="accept" data-slug="${esc(r.slug)}">Aceptar</button>`
          + (r.status === 'rejected' ? `<button class="btn btn-ghost btn-s" data-act="reopen" data-slug="${esc(r.slug)}">Reabrir</button>` : `<button class="btn btn-ghost btn-s" data-act="reject" data-slug="${esc(r.slug)}">Descartar</button>`);
      const other = r.spellings.filter(w => w !== r.word);
      return `<tr id="voc-${esc(r.slug)}" class="${r.slug === vocTarget ? 'hl' : ''}">
        <td class="w"><b>${esc(r.word)}</b>${st}${other.length ? `<small>También: ${esc(other.join(', '))}</small>` : ''}</td>
        <td class="n">${n(r.proposers)}${r.proposals > r.proposers ? `<small class="muted"> (${n(r.proposals)} propuestas)</small>` : ''}</td>
        <td class="n">${n(r.takes)}<small class="muted"> · ${n(r.signersReady)} con ${d.minTakes} tomas</small></td>
        <td class="m">${r.meanings.length ? esc(r.meanings.join(' · ')) : '<span class="muted">—</span>'}${r.regions.length ? `<small>${esc(r.regions.join(' · '))}</small>` : ''}</td>
        <td class="n">${esc(dfull(r.lastAt))}</td>
        <td><div class="acts">${acts}</div></td></tr>`;
    }).join('') : '<tr><td colspan="6" class="muted">Sin palabras en esta vista.</td></tr>';
  }

  async function loadVoc() {
    try {
      if (demo) { voc = sampleVoc(); return renderVoc(); }
      const r = await fetch('/api/admin/proposals', { headers: { accept: 'application/json' } });
      if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || `Error ${r.status}`);
      voc = await r.json(); renderVoc();
    } catch (e) {
      $('#voc-cloud').innerHTML = `<span class="empty">No pudimos cargar las propuestas: ${esc(e.message)}</span>`;
    }
  }

  $$('#voc-filter button').forEach(b => b.addEventListener('click', () => {
    vocFilter = b.dataset.f;
    $$('#voc-filter button').forEach(x => x.setAttribute('aria-pressed', String(x === b)));
    if (voc) renderVoc();
  }));
  $('#voc-cloud').addEventListener('click', ev => {
    const b = ev.target.closest('button[data-slug]'); if (!b) return;
    vocTarget = b.dataset.slug; renderVoc();
    $('#voc-' + CSS.escape(vocTarget))?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  });

  const dlg = $('#voc-dlg');
  let pending = null;
  $('#voc-rows').addEventListener('click', ev => {
    const b = ev.target.closest('button[data-act]'); if (!b) return;
    const r = voc.rows.find(x => x.slug === b.dataset.slug); if (!r) return;
    pending = { slug: r.slug, action: b.dataset.act };
    const t = { accept: ['Aceptar palabra', `«${r.word}» aparecerá en el catálogo de la app y en las asignaciones de los signantes. Sus ${r.takes} tomas grabadas pasan a su carpeta y cuentan para el avance.`, 'Aceptar'],
      reject: r.status === 'accepted'
        ? ['Retirar del catálogo', `«${r.word}» dejará de aparecer en la app. Las tomas ya grabadas se conservan.`, 'Retirar']
        : ['Descartar propuesta', `«${r.word}» saldrá de la lista por revisar. Si alguien más la propone, volverá a aparecer.`, 'Descartar'],
      reopen: ['Reabrir propuesta', `«${r.word}» vuelve a la lista por revisar.`, 'Reabrir'] }[pending.action];
    $('#voc-dlg-t').textContent = t[0]; $('#voc-dlg-p').textContent = t[1]; $('#voc-ok').textContent = t[2];
    $('#voc-word-l').hidden = pending.action !== 'accept';
    $('#voc-word').value = r.word; $('#voc-note').value = ''; $('#voc-dlg-err').hidden = true;
    dlg.showModal();
  });
  $('#voc-form').addEventListener('submit', async ev => {
    if (ev.submitter?.value !== 'ok' || !pending) return;
    ev.preventDefault();
    const btn = $('#voc-ok'); btn.disabled = true;
    try {
      const body = { action: pending.action, note: $('#voc-note').value };
      if (pending.action === 'accept') body.word = $('#voc-word').value.trim();
      if (demo) {
        const r = voc.rows.find(x => x.slug === pending.slug), now = new Date().toISOString();
        Object.assign(r, { status: { accept: 'accepted', reject: 'rejected', reopen: 'pending' }[pending.action], decidedAt: now, newSinceDecision: 0, word: body.word || r.word });
        r.needsReview = r.status === 'pending';
        voc.accepted = voc.rows.filter(x => x.status === 'accepted').length; voc.lastReviewAt = now; voc.newSinceReview = 0;
      } else {
        const res = await fetch(`/api/admin/proposals/${encodeURIComponent(pending.slug)}/decision`, { method: 'POST', headers: { 'content-type': 'application/json', accept: 'application/json' }, body: JSON.stringify(body) });
        if (!res.ok) throw new Error((await res.json().catch(() => ({}))).error || `Error ${res.status}`);
        await loadVoc();
      }
      if (demo) renderVoc();
      dlg.close(); pending = null;
    } catch (e) {
      $('#voc-dlg-err').textContent = e.message; $('#voc-dlg-err').hidden = false;
    } finally { btn.disabled = false; }
  });

  function sampleVoc() {
    const mk = (word, proposers, takes, ready, extra = {}) => ({ slug: word.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '_'), word, spellings: [word], status: 'pending', decidedAt: null,
      proposers, proposals: proposers + (proposers > 4 ? 2 : 0), takes, signersReady: ready, meanings: [], regions: [], firstAt: '2026-12-02T10:00:00Z', lastAt: `2026-12-${String(10 + (proposers % 9)).padStart(2, '0')}T10:00:00Z`,
      newSinceDecision: proposers, needsReview: true, popular: proposers >= 3, ...extra });
    vocDemoRows ||= [
      mk('Tamal', 9, 27, 8, { meanings: ['Comida de maíz envuelta en hoja'], regions: ['Ciudad de México', 'Puebla'], spellings: ['Tamal', 'tamales'] }),
      mk('Metro', 7, 18, 5, { meanings: ['Transporte subterráneo'], regions: ['Ciudad de México'] }),
      mk('Vacuna', 6, 15, 5, { meanings: ['Inyección para prevenir enfermedades'] }),
      mk('Abuela', 5, 15, 5, { meanings: ['Mamá de mi mamá o de mi papá'] }),
      mk('Celular', 5, 12, 4), mk('Escuela', 4, 12, 4), mk('Urgencias', 4, 9, 3, { meanings: ['Área del hospital para emergencias'] }),
      mk('Taco', 3, 9, 3), mk('Farmacia', 3, 6, 2), mk('Policía', 2, 6, 2), mk('Cumpleaños', 2, 3, 1), mk('Mole', 1, 3, 1, { regions: ['Oaxaca'] }),
      mk('Camión', 1, 3, 1), mk('Internet', 1, 0, 0),
      mk('Cine', 6, 18, 6, { status: 'accepted', needsReview: false, decidedAt: '2026-12-15T18:00:00Z', newSinceDecision: 0 }),
      mk('Pozole', 4, 12, 4, { status: 'accepted', needsReview: false, decidedAt: '2026-12-15T18:00:00Z', newSinceDecision: 0 }),
      mk('Xd', 1, 0, 0, { status: 'rejected', needsReview: false, decidedAt: '2026-12-15T18:00:00Z', newSinceDecision: 0 }),
    ];
    const rows = vocDemoRows;
    return { rows, lastReviewAt: '2026-12-15T18:00:00Z', newSinceReview: 23, accepted: rows.filter(r => r.status === 'accepted').length, reviewMinProposers: 3, minTakes: 3 };
  }

  // ---------- Contribuciones de señas (archivos de puntos de la app y de la web) ----------
  const SOURCE = { web: 'Web', ios: 'iPhone', android: 'Android' };
  const CONTEXT = { back: 'cámara trasera', front: 'cámara frontal' };
  let con = null, conFilter = '', conLimit = 50, conStops = [], conOpen = null;

  /** Una fila por persona y palabra, con sus tomas adentro. */
  function conGroups() {
    const m = new Map();
    for (const r of con.rows) {
      const k = `${r.signer}|${r.kind}|${r.label}`;
      if (!m.has(k)) m.set(k, { key: k, word: r.word, signer: r.signer, kind: r.kind, takes: [], at: r.at });
      m.get(k).takes.push(r);
    }
    return [...m.values()];
  }
  const ok = r => r.status === 'accepted';
  function renderCon() {
    const rows = con.rows.filter(ok), all = conGroups();
    const complete = all.filter(g => g.kind === 'vocabulary' && g.takes.filter(ok).length >= con.minTakes);
    $('#con-stats').innerHTML = mini('Desde la web', n(rows.filter(r => r.source === 'web').length)) + mini('Desde iPhone', n(rows.filter(r => r.source === 'ios').length))
      + mini('Desde Android', n(rows.filter(r => r.source === 'android').length)) + mini('Personas', n(new Set(rows.map(r => r.signer)).size))
      + mini('Palabras listas para entrenar', n(new Set(complete.map(g => g.word)).size)) + mini('Rechazadas al revisar', n(con.rows.length - rows.length));
    const plain = s => s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase();
    const q = plain($('#con-q').value.trim());
    const list = all.filter(g => (!conFilter || g.takes.some(t => t.source === conFilter)) && (!q || plain(g.word + ' ' + g.signer).includes(q)));
    $('#con-rows').innerHTML = list.slice(0, conLimit).map(g => {
      const good = g.takes.filter(ok).length, bad = g.takes.length - good;
      return `<tr><td class="w"><b>${esc(g.word)}</b>${g.kind === 'suggestion' ? '<span class="st">Propuesta</span>' : ''}</td>
        <td class="n">${esc(g.signer)}</td>
        <td class="n">${good} de ${con.minTakes}${bad ? `<small class="muted"> · ${bad} ${bad === 1 ? 'rechazada' : 'rechazadas'}</small>` : ''}</td>
        <td>${esc([...new Set(g.takes.map(t => SOURCE[t.source] || '—'))].join(', '))}</td>
        <td class="n">${esc(dfull(g.at))}</td>
        <td><div class="acts"><button class="btn btn-light btn-s" type="button" data-con="${esc(g.key)}">Ver</button></div></td></tr>`;
    }).join('') || `<tr><td colspan="6" class="muted">${con.rows.length ? 'Nada coincide con esta búsqueda.' : 'Todavía no hay tomas de la comunidad.'}</td></tr>`;
    $('#con-more').hidden = list.length <= conLimit;
  }

  async function loadCon() {
    try {
      if (demo) con ||= sampleCon();
      else {
        const r = await fetch('/api/admin/contributions', { headers: { accept: 'application/json' } });
        if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || `Error ${r.status}`);
        con = await r.json();
      }
      renderCon();
    } catch (e) { $('#con-rows').innerHTML = `<tr><td colspan="6">No pudimos cargar las contribuciones: ${esc(e.message)}</td></tr>`; }
  }

  async function openCon(key) {
    const g = conGroups().find(x => x.key === key); if (!g) return;
    conOpen = key; conStops.forEach(f => f()); conStops = [];
    $('#con-err').hidden = true;
    $('#con-dlg-t').textContent = `${g.word} · ${g.signer}`;
    $('#con-dlg-p').textContent = 'Animación de los puntos enviados. Comprueba que la seña corresponde a la palabra.';
    const takes = [...g.takes].sort((a, b) => a.take - b.take || a.at.localeCompare(b.at));
    $('#con-takes').innerHTML = takes.map((t, i) => `<figure class="${ok(t) ? '' : 'off'}"><canvas role="img" aria-label="Animación de la toma ${i + 1}"></canvas>
      <figcaption>Toma ${i + 1} · ${(t.durationMs / 1000).toFixed(1)} s · ${Math.round(t.fps)} cuadros/s<br>${esc([SOURCE[t.source], CONTEXT[t.camera], t.device].filter(Boolean).join(' · '))}</figcaption>
      <button class="btn btn-ghost btn-s" type="button" data-rev="${ok(t) ? 'reject' : 'restore'}" data-signer="${esc(t.signer)}" data-id="${esc(t.id)}">${ok(t) ? 'Rechazar' : 'Restaurar'}</button></figure>`).join('');
    if (!$('#con-dlg').open) $('#con-dlg').showModal();
    const core = await import('/js/contribuir-core.js');
    await Promise.all(takes.map(async (t, i) => {
      const fig = $$('#con-takes figure')[i];
      try {
        let csv = t.csv;
        if (!csv) {
          const r = await fetch(`/api/admin/contributions/${encodeURIComponent(t.signer)}/${encodeURIComponent(t.id)}/points`, { headers: { accept: 'application/json' } });
          const j = await r.json().catch(() => ({}));
          if (!r.ok) throw new Error(j.error || `Error ${r.status}`);
          csv = j.csv;
        }
        if (conOpen !== key || !fig.isConnected) return;
        conStops.push(core.replay($('canvas', fig), core.fromCsv(csv), { aspect: t.imageWidth && t.imageHeight ? t.imageHeight / t.imageWidth : 9 / 16 }));
      } catch (e) { $('figcaption', fig).append(` · ${e.message}`); }
    }));
  }
  $('#con-rows').addEventListener('click', ev => { const b = ev.target.closest('[data-con]'); if (b) openCon(b.dataset.con); });
  $('#con-takes').addEventListener('click', async ev => {
    const b = ev.target.closest('[data-rev]'); if (!b) return;
    b.disabled = true;
    try {
      const { signer, id, rev } = b.dataset;
      if (!demo) {
        const r = await fetch(`/api/admin/contributions/${encodeURIComponent(signer)}/${encodeURIComponent(id)}/review`, { method: 'POST', headers: { 'content-type': 'application/json', accept: 'application/json' }, body: JSON.stringify({ action: rev }) });
        if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || `Error ${r.status}`);
      }
      con.rows.find(x => x.id === id && x.signer === signer).status = rev === 'reject' ? 'rejected' : 'accepted';
      renderCon(); await openCon(conOpen);
    } catch (e) { b.disabled = false; $('#con-err').textContent = e.message; $('#con-err').hidden = false; }
  });
  $('#con-close').addEventListener('click', () => $('#con-dlg').close());
  $('#con-dlg').addEventListener('close', () => { conOpen = null; conStops.forEach(f => f()); conStops = []; });
  $('#con-q').addEventListener('input', () => { conLimit = 50; if (con) renderCon(); });
  $('#con-more').addEventListener('click', () => { conLimit += 100; renderCon(); });
  $$('#con-filter button').forEach(b => b.addEventListener('click', () => {
    conFilter = b.dataset.f; conLimit = 50;
    $$('#con-filter button').forEach(x => x.setAttribute('aria-pressed', String(x === b)));
    if (con) renderCon();
  }));
  $('#con-csv').addEventListener('click', () => {
    if (!con) return;
    const cols = ['path', 'kind', 'label', 'word', 'signer', 'take', 'source', 'camera', 'device', 'durationMs', 'fps', 'frames', 'validFrames', 'imageWidth', 'imageHeight', 'at'];
    // Un apóstrofo delante evita que Excel ejecute como fórmula un texto que escribió otra persona.
    const cell = v => `"${String(v ?? '').replace(/^[=+\-@]/, "'$&").replace(/"/g, '""')}"`;
    const csv = '\ufeff' + [cols, ...con.rows.filter(ok).map(r => cols.map(c => r[c]))].map(l => l.map(cell).join(',')).join('\n');
    const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([csv], { type: 'text/csv' }));
    a.download = `contribuciones-lisa-${new Date().toISOString().slice(0, 10)}.csv`; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 1000);
  });

  function sampleCon() {
    // Figura inventada: hombros, brazos y una mano que saluda.
    const csv = phase => Array.from({ length: 45 }, (_, i) => {
      const s = Math.sin(i / 5 + phase), pose = Array(100).fill('0.0'), hand = [];
      const p = (j, x, y) => pose.splice(j * 4, 4, x, y, 0, 0.99);
      p(0, 0.51, 0.29); p(2, 0.525, 0.27); p(5, 0.495, 0.27); p(7, 0.55, 0.28); p(8, 0.47, 0.28); p(9, 0.52, 0.33); p(10, 0.5, 0.33);
      p(11, 0.6, 0.47); p(12, 0.42, 0.47); p(13, 0.63, 0.7); p(14, 0.36, 0.68); p(15, 0.6, 0.88); p(16, 0.36 + s * 0.03, 0.46); p(23, 0.57, 0.95); p(24, 0.45, 0.95);
      for (let j = 0; j < 21; j++) { const f = Math.floor((j - 1) / 4), k = j ? ((j - 1) % 4) + 1 : 0; hand.push(0.36 + s * 0.03 + (j ? (f - 2) * 0.006 * k + s * 0.006 * k : 0), 0.44 - k * 0.032, 0); }
      return [1, 'hola', i, i * 33, ...hand, ...Array(63).fill('0.0'), ...pose].join(',');
    }).join('\n');
    const rows = [];
    [['hola', 'S-7K3Q9', 'web'], ['gracias', 'S-7K3Q9', 'web'], ['hospital', 'S-M4P2X', 'ios'], ['doctor', 'S-B81TZ', 'android'], ['Tamal', 'S-M4P2X', 'ios']].forEach(([word, signer, source], g) => {
      for (let take = 1; take <= 3; take++) rows.push({ id: `${g}${take}`, signer, word, label: word.toLowerCase(), kind: word === 'Tamal' ? 'suggestion' : 'vocabulary', take, status: g === 3 && take === 3 ? 'rejected' : 'accepted', source,
        camera: 'back', device: source === 'web' ? 'Web Chrome 143 Android GPU' : source === 'ios' ? 'iPhone16,1 iOS 27.2' : 'Google Pixel 9 Android 16', durationMs: 1450, fps: 30, frames: 45, validFrames: 45, imageWidth: 1280, imageHeight: 720, path: '', at: `2026-12-2${2 - (g >> 1)}T1${take}:00:00Z`, csv: csv(g + take) });
    });
    return { rows, minTakes: 3 };
  }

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
