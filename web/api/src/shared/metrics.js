// Métricas del sitio y del panel de administración: funciones puras (sin Azure) para probarlas con `node --test`.
'use strict';
const crypto = require('node:crypto');

// Eventos que acepta POST /api/events. Cualquier otro nombre o propiedad se descarta.
const EVENTS = Object.freeze({
  page_view: ['path', 'ref', 'utm', 'ruta'],
  store_click: ['store', 'place'],          // botones App Store / Google Play
  signer_cta: ['place'],                    // clic en "contribuir como signante"
  support_cta: ['place'],                   // clic en "apoyar" (lleva a #apoya o al registro de apoyo)
  donate_click: ['amount', 'place'],        // clic en "Aportar $X"
  register_step: ['step', 'ruta'],          // avance en el asistente de registro (2 Google, 3 perfil, 4 avisos)
  register_done: ['ruta'],                  // confirmación en el navegador (la cifra oficial sale de la tabla Contributors)
});
const STORES = new Set(['ios', 'android']);
const BOT = /bot|crawl|spider|slurp|preview|monitor|headless|lighthouse|pingdom|uptime|curl|wget|python|axios|node-fetch|go-http|java\//i;

const clean = (v, max = 60) => (typeof v === 'string' || typeof v === 'number' ? String(v).replace(/[\u0000-\u001f]/g, '').trim().slice(0, max) : '');
const day = (d = new Date()) => d.toISOString().slice(0, 10);

/** Valida un evento del navegador. Devuelve null si debe ignorarse. */
function sanitizeEvent(body, { userAgent = '' } = {}) {
  if (!body || typeof body !== 'object' || BOT.test(userAgent) || !userAgent) return null;
  const keys = EVENTS[body.name];
  if (!keys) return null;
  const props = {};
  for (const k of keys) { const v = clean(body.props?.[k], k === 'path' ? 120 : 60); if (v) props[k] = v; }
  if (body.name === 'store_click') {
    const s = props.store?.toLowerCase();
    props.store = /app ?store|ios|iphone/.test(s || '') ? 'ios' : /play|android/.test(s || '') ? 'android' : '';
    if (!STORES.has(props.store)) return null;
  }
  if (props.ref) props.ref = props.ref.replace(/^https?:\/\//, '').split('/')[0].toLowerCase();
  return { name: body.name, props, device: /mobi|iphone|android/i.test(userAgent) ? 'móvil' : 'escritorio' };
}

/**
 * Identificador anónimo de visitante: hash de IP + navegador + día + sal secreta.
 * Cambia cada día y no se puede revertir; no usamos cookies ni guardamos la IP.
 */
function visitorHash({ ip = '', userAgent = '', date = day(), salt = '' }) {
  return crypto.createHash('sha256').update(`${salt}|${date}|${ip}|${userAgent}`).digest('base64url').slice(0, 16);
}

/** Lista de días (YYYY-MM-DD) desde hace `days - 1` días hasta hoy, en UTC. */
function dayRange(days, now = new Date()) {
  const out = [];
  for (let i = days - 1; i >= 0; i--) out.push(day(new Date(now.getTime() - i * 86400000)));
  return out;
}

const uniq = rows => new Set(rows.map(r => `${r.partitionKey}|${r.v}`)).size;
const countBy = (rows, f) => rows.reduce((m, r) => { const k = f(r); if (k) m[k] = (m[k] || 0) + 1; return m; }, {});
const top = (m, n = 8) => Object.entries(m).sort((a, b) => b[1] - a[1]).slice(0, n).map(([key, count]) => ({ key, count }));
const isSignerRoute = r => r === 'signante' || r === 'ambos';
const isMoneyRoute = r => r === 'apoyo' || r === 'ambos';

/**
 * Resumen para el panel.
 * events: filas de la tabla Events (partitionKey = día, name, v, y propiedades planas).
 * contributors, clips, donations: filas de sus tablas. labelStats: salida de store.allStats().
 */
function summarize({ days, events = [], contributors = [], clips = [], donations = [], labelStats = {}, storageBytes = null, now = new Date(), paymentsLive = false }) {
  const range = dayRange(days, now);
  const since = range[0];
  const inRange = iso => typeof iso === 'string' && iso.slice(0, 10) >= since;
  const ev = n => events.filter(e => e.name === n);

  // Tráfico
  const views = ev('page_view');
  const viewsByDay = countBy(views, r => r.partitionKey);
  const visitorsByDay = {};
  for (const r of views) (visitorsByDay[r.partitionKey] ||= new Set()).add(r.v);
  const traffic = {
    pageViews: views.length,
    visitors: uniq(views),
    daily: range.map(d => ({ date: d, views: viewsByDay[d] || 0, visitors: visitorsByDay[d]?.size || 0 })),
    pages: top(countBy(views, r => r.path || '/')),
    referrers: top(countBy(views.filter(r => r.ref && !/lisa\.iscit\.com\.mx|azurestaticapps\.net/.test(r.ref)), r => r.ref)),
    campaigns: top(countBy(views, r => r.utm)),
    devices: top(countBy(views, r => r.device)),
  };

  // Descargas (hoy simuladas: el clic abre "muy pronto")
  const stores = ev('store_click');
  const downloads = {
    ios: stores.filter(r => r.store === 'ios').length,
    android: stores.filter(r => r.store === 'android').length,
    visitors: uniq(stores),
    daily: range.map(d => ({ date: d, ios: 0, android: 0 })),
  };
  const dIdx = Object.fromEntries(downloads.daily.map((r, i) => [r.date, i]));
  for (const r of stores) if (dIdx[r.partitionKey] != null) downloads.daily[dIdx[r.partitionKey]][r.store]++;

  // Embudo de signantes
  const steps = ev('register_step');
  const stepVisitors = (s, pred = () => true) => uniq(steps.filter(r => String(r.step) === String(s) && pred(r)));
  const regViews = views.filter(r => /registro/.test(r.path || ''));
  const live = contributors.filter(c => c.status !== 'revoked');
  const newIn = contributors.filter(c => inRange(c.createdAt));
  const signerFunnel = [
    { key: 'cta', label: 'Clic en "contribuir como signante"', value: uniq(ev('signer_cta')) },
    { key: 'view', label: 'Abrieron el registro como signante', value: uniq(regViews.filter(r => isSignerRoute(r.ruta))) },
    { key: 'google', label: 'Entraron con Google', value: stepVisitors(3, r => isSignerRoute(r.ruta)) },
    { key: 'consent', label: 'Llegaron a los avisos', value: stepVisitors(4, r => isSignerRoute(r.ruta)) },
    { key: 'done', label: 'Registro completo', value: newIn.filter(c => isSignerRoute(c.ruta)).length },
  ];
  const withClips = new Set(clips.filter(c => c.status === 'accepted').map(c => c.partitionKey));
  const signers = {
    funnel: signerFunnel,
    total: live.filter(c => isSignerRoute(c.ruta)).length,
    active: live.filter(c => isSignerRoute(c.ruta) && c.status === 'active').length,
    pending: live.filter(c => c.status === 'pending').length,
    revoked: contributors.filter(c => c.status === 'revoked').length,
    recording: [...withClips].filter(id => live.some(c => c.rowKey === id)).length,
    byState: top(countBy(live.filter(c => isSignerRoute(c.ruta)), c => { try { return JSON.parse(c.perfil || '{}').estado; } catch { return null; } }), 12),
    cumulative: cumulativeBy(live.filter(c => isSignerRoute(c.ruta)), c => c.createdAt, range),
  };

  // Apoyo económico (pagos confirmados de la web; los de las apps se ven en cada tienda)
  const donateClicks = ev('donate_click');
  const supporters = live.filter(c => isMoneyRoute(c.ruta));
  const pledgeOf = c => { try { return Number(JSON.parse(c.perfil || '{}').monto) || 0; } catch { return 0; } };
  const paid = donations.filter(d => d.status === 'paid');
  const paidIn = paid.filter(d => inRange(d.createdAt));
  const support = {
    paymentsLive,
    funnel: [
      { key: 'cta', label: 'Clic en "apoyar"', value: uniq(ev('support_cta')) },
      { key: 'click', label: 'Clic en "Aportar"', value: uniq(donateClicks) },
      { key: 'reg', label: 'Se registraron para apoyar', value: newIn.filter(c => isMoneyRoute(c.ruta)).length },
      { key: 'paid', label: 'Aportaron (pago confirmado)', value: new Set(paidIn.map(d => d.contributorId || d.rowKey)).size },
    ],
    amounts: top(countBy(donateClicks, r => r.amount), 6),
    supporters: supporters.length,
    pledgedMxn: supporters.reduce((s, c) => s + pledgeOf(c), 0),
    raisedMxn: paid.reduce((s, d) => s + (Number(d.amountMxn) || 0), 0),
    raisedInRangeMxn: paidIn.reduce((s, d) => s + (Number(d.amountMxn) || 0), 0),
    payments: paid.length,
    byChannel: top(countBy(paid, d => d.channel), 4),
  };

  // Base de clips (respaldo en la nube; el procesamiento ocurre en el equipo local)
  const accepted = clips.filter(c => c.status === 'accepted');
  const statsRows = Object.values(labelStats);
  const clipsOut = {
    accepted: accepted.length,
    bytes: accepted.reduce((s, c) => s + (Number(c.bytes) || 0), 0),
    storageBytes,
    newInRange: accepted.filter(c => inRange(c.committedAt)).length,
    rejected: clips.filter(c => c.status === 'rejected').length,
    abandoned: clips.filter(c => c.status === 'issued').length,
    deleted: clips.filter(c => c.status === 'deleted').length,
    suggestions: accepted.filter(c => c.kind === 'suggestion').length,
    signers: new Set(accepted.map(c => c.partitionKey)).size,
    cumulative: cumulativeBy(accepted, c => c.committedAt, range, c => Number(c.bytes) || 0),
    labels: {
      total: statsRows.length,
      complete: statsRows.filter(s => s.signers >= s.target).length,
      withCommunity: statsRows.filter(s => s.communitySigners > 0).length,
      avgSigners: statsRows.length ? +(statsRows.reduce((a, s) => a + (s.signers || 0), 0) / statsRows.length).toFixed(2) : 0,
    },
    topLabels: Object.entries(labelStats).filter(([, s]) => s.totalTakes > 0).sort((a, b) => b[1].totalTakes - a[1].totalTakes).slice(0, 10)
      .map(([label, s]) => ({ label, takes: s.totalTakes, signers: s.signers })),
  };

  return { generatedAt: now.toISOString(), days, since, traffic, downloads, signers, support, clips: clipsOut };
}

/** Serie acumulada por día: total al cierre de cada día del rango (incluye lo anterior al rango). */
function cumulativeBy(rows, dateOf, range, weight) {
  const since = range[0];
  let count = 0, sum = 0;
  const perDay = {};
  for (const r of rows) {
    const d = (dateOf(r) || '').slice(0, 10);
    if (!d) continue;
    const w = weight ? weight(r) : 0;
    if (d < since) { count++; sum += w; continue; }
    (perDay[d] ||= { n: 0, w: 0 }).n++;
    perDay[d].w += w;
  }
  return range.map(d => {
    count += perDay[d]?.n || 0; sum += perDay[d]?.w || 0;
    return weight ? { date: d, count, bytes: sum } : { date: d, count };
  });
}

// ---- Acceso al panel ----
const CLAIM_EMAIL = ['preferred_username', 'email', 'upn', 'emails',
  'http://schemas.xmlsoap.org/ws/2005/05/identity/claims/emailaddress',
  'http://schemas.xmlsoap.org/ws/2005/05/identity/claims/upn',
  'http://schemas.xmlsoap.org/ws/2005/05/identity/claims/name'];
const CLAIM_TENANT = ['tid', 'http://schemas.microsoft.com/identity/claims/tenantid'];

/** ¿Este usuario de la API puede ver el panel? Solo cuentas Microsoft (Entra ID de ISC) en LISA_ADMIN_EMAILS. */
function isAdmin(principal, { adminEmails = '' } = {}) {
  if (!principal || principal.identityProvider !== 'aad') return false;
  const allowed = new Set(String(adminEmails).split(/[,;\s]+/).map(s => s.trim().toLowerCase()).filter(Boolean));
  return allowed.has(String(principal.userDetails || '').trim().toLowerCase());
}

/**
 * Roles para Static Web Apps (rolesSource). Hoy no se usa: el inicio de sesión fallaba con rolesSource activo. Solo cuentas Microsoft del tenant de ISC
 * que estén en LISA_ADMIN_EMAILS reciben el rol "admin". Google nunca lo recibe.
 */
function rolesFor(payload, { adminEmails = '', tenantId = '' } = {}) {
  if (!payload || payload.identityProvider !== 'aad') return [];
  const claims = Array.isArray(payload.claims) ? payload.claims : [];
  const val = typs => claims.filter(c => typs.includes(c.typ)).map(c => String(c.val || '').toLowerCase());
  const allowed = new Set(String(adminEmails).split(/[,;\s]+/).map(s => s.trim().toLowerCase()).filter(Boolean));
  if (!allowed.size) return [];
  if (tenantId) {
    const tids = val(CLAIM_TENANT);
    if (!tids.includes(tenantId.toLowerCase())) return [];
  }
  const emails = new Set([String(payload.userDetails || '').toLowerCase(), ...val(CLAIM_EMAIL)]);
  return [...emails].some(e => allowed.has(e)) ? ['admin'] : [];
}

module.exports = { EVENTS, sanitizeEvent, visitorHash, dayRange, summarize, cumulativeBy, rolesFor, isAdmin, day };
