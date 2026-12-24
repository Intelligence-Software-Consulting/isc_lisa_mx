// Reglas de negocio puras (sin Azure) para poder probarlas con `node --test`.
// Contrato compartido con iOS y Android: contracts/contribution_contract.v1.json
'use strict';

const labels = require('../../data/labels.v1.json').labels.map(l => l.id);
const LABELS = new Set(labels);

const RULES = Object.freeze({
  minTakesPerLabel: 3,        // tomas válidas por signante y palabra
  maxTakesPerLabel: 3,        // exactamente 3 tomas por persona y palabra, sin extras
  targetSignersPerLabel: 10,  // meta comunitaria por palabra
  minDurationMs: 800,
  maxDurationMs: 4000,
  minFps: 15,                 // cuadros CON PUNTOS por segundo (ya no se sube video; ver keypoints)
  minValidFrameRatio: 0.8,    // cuadros con pose + al menos una mano (igual que el filtro de entrenamiento)
  maxKeypointsBytes: 1024 * 1024, // un CSV de 4 s a 30 FPS pesa ~250 KB
  csvColumns: 230,            // VIDEO_SAMPLE, CLASSIFICATION, FRAME, TIMESTAMP + 226 (RH63 | LH63 | POSE100), como la tesis
  consentVersion: '2026-12-23',
  reviewMinProposers: 3,      // en el panel se resaltan las propuestas con al menos 3 personas distintas
});

const REQUIRED_CONSENTS = {
  signante: ['privacy', 'image_training', 'contribution_terms'],
  apoyo: ['privacy'],
  ambos: ['privacy', 'image_training', 'contribution_terms'],
};
const KNOWN_CONSENTS = new Set(['privacy', 'image_training', 'contribution_terms', 'image_promotion', 'public_credit', 'newsletter']);

const ESTADOS = new Set(['Aguascalientes', 'Baja California', 'Baja California Sur', 'Campeche', 'Chiapas', 'Chihuahua', 'Ciudad de México', 'Coahuila', 'Colima', 'Durango', 'Estado de México', 'Guanajuato', 'Guerrero', 'Hidalgo', 'Jalisco', 'Michoacán', 'Morelos', 'Nayarit', 'Nuevo León', 'Oaxaca', 'Puebla', 'Querétaro', 'Quintana Roo', 'San Luis Potosí', 'Sinaloa', 'Sonora', 'Tabasco', 'Tamaulipas', 'Tlaxcala', 'Veracruz', 'Yucatán', 'Zacatecas', 'Vivo fuera de México']);

class InputError extends Error { constructor(msg) { super(msg); this.status = 400; } }
const fail = msg => { throw new InputError(msg); };
const str = (v, max = 120) => (typeof v === 'string' ? v.trim().slice(0, max) : '');

/** Valida el cuerpo de registro (web o app) y devuelve un objeto limpio. */
function validateRegistration(body) {
  if (!body || typeof body !== 'object') fail('Solicitud vacía.');
  const ruta = body.ruta;
  if (!REQUIRED_CONSENTS[ruta]) fail('Elige cómo quieres participar.');
  const p = body.perfil || {};
  const perfil = {
    nombre: str(p.nombre, 80), estado: str(p.estado, 40), edad: str(p.edad, 20),
    relacion: str(p.relacion, 20) || null, anios: str(p.anios, 20) || null,
    mano: ['derecha', 'izquierda', 'ambas'].includes(p.mano) ? p.mano : null,
    comunidad: str(p.comunidad, 120) || null,
    monto: ['19', '49', '99', '199', '299', 'otro'].includes(String(p.monto)) ? String(p.monto) : null,
  };
  if (perfil.nombre.length < 2) fail('Escribe tu nombre.');
  if (!ESTADOS.has(perfil.estado)) fail('Elige un estado válido.');
  if (!perfil.edad) fail('Elige tu rango de edad.');
  if (p.mayorDeEdad !== true) fail('Solo pueden participar personas mayores de 18 años.');
  if (ruta !== 'apoyo' && !perfil.relacion) fail('Cuéntanos tu relación con la LSM.');

  const consents = {};
  for (const c of Array.isArray(body.consents) ? body.consents : []) {
    if (KNOWN_CONSENTS.has(c?.id)) consents[c.id] = { granted: c.granted === true, version: str(c.version, 20) };
  }
  for (const id of REQUIRED_CONSENTS[ruta]) {
    const c = consents[id];
    if (!c?.granted) fail('Faltan consentimientos obligatorios.');
    if (c.version !== RULES.consentVersion) fail('La versión del aviso cambió. Recarga la página y vuelve a revisarlo.');
  }
  return { ruta, perfil, consents, isSigner: ruta !== 'apoyo' };
}

/** Valida los metadatos de un clip antes de emitir la URL de subida. */
function validateClipRequest(req, { takesSoFar = 0, knownLabels = LABELS } = {}) {
  const kind = req?.kind === 'suggestion' ? 'suggestion' : 'vocabulary';
  if (kind === 'vocabulary' && !knownLabels.has(req.label)) fail('Palabra desconocida.');
  if (kind === 'suggestion' && !/^[a-z0-9-]{6,40}$/.test(req.suggestionId || '')) fail('Propuesta desconocida.');
  const d = Number(req.durationMs), fps = Number(req.fps), r = Number(req.validFrameRatio);
  if (!(d >= RULES.minDurationMs && d <= RULES.maxDurationMs)) fail('La toma debe durar entre 0.8 y 4 segundos.');
  if (!(fps >= RULES.minFps)) fail(`La toma necesita al menos ${RULES.minFps} cuadros con puntos por segundo.`);
  if (!(r >= RULES.minValidFrameRatio)) fail('No se vio bien el cuerpo o las manos en la toma.');
  if (takesSoFar >= RULES.maxTakesPerLabel) fail('Ya tienes suficientes tomas de esta palabra. ¡Gracias!');
  const w = Math.round(Number(req.imageWidth)) || 0, h = Math.round(Number(req.imageHeight)) || 0;
  const camera = ['front', 'back'].includes(req.camera) ? req.camera : '';
  return { kind, label: kind === 'vocabulary' ? req.label : undefined, suggestionId: kind === 'suggestion' ? req.suggestionId : undefined, take: takesSoFar + 1, durationMs: d, fps, validFrameRatio: r,
    imageWidth: w > 0 && w <= 8192 ? w : 0, imageHeight: h > 0 && h <= 8192 ? h : 0, camera };
}

/**
 * Revisa el CSV de puntos que subió la app ANTES de aceptarlo: nunca se guarda un archivo que no
 * sea exactamente el formato de la tesis (LSM_DATA_02_TOTAL_CSV), así que un video u otra cosa
 * se rechaza y se borra. Sin encabezado; una fila por cuadro con 230 columnas:
 *   VIDEO_SAMPLE (número de toma), CLASSIFICATION (palabra), FRAME, TIMESTAMP (ms), RH63, LH63, POSE100.
 * Devuelve { frames, validFrames, validRatio }.
 */
function validateKeypointsCsv(text, { classification } = {}) {
  if (typeof text !== 'string' || !text.length) fail('El archivo de puntos está vacío.');
  const rows = text.split(/\r?\n/).filter(l => l.length);
  if (rows.length < 5 || rows.length > 600) fail('El archivo de puntos no tiene un número de cuadros válido.');
  let valid = 0, lastFrame = -1;
  for (const line of rows) {
    const c = line.split(',');
    if (c.length !== RULES.csvColumns) fail('El archivo de puntos no tiene el formato de 230 columnas.');
    if (classification && c[1] !== classification) fail('El archivo de puntos no corresponde a la palabra.');
    const frame = Number(c[2]);
    if (!Number.isInteger(frame) || frame <= lastFrame || !Number.isFinite(Number(c[3]))) fail('El archivo de puntos tiene cuadros fuera de orden.');
    lastFrame = frame;
    let hands = false, pose = false;
    for (let i = 4; i < c.length; i++) {
      const v = Number(c[i]);
      if (!Number.isFinite(v) || Math.abs(v) > 100) fail('El archivo de puntos tiene valores inválidos.');
      if (v !== 0) { if (i < 4 + 126) hands = true; else pose = true; }
    }
    if (hands && pose) valid++;
  }
  return { frames: rows.length, validFrames: valid, validRatio: valid / rows.length };
}

/** De dónde vino una toma: 'web' (contribuir.html), 'ios' o 'android'. Las tomas anteriores no traen `source`: se deduce del modelo. */
function clipSource(c) {
  if (c.source) return c.source;
  return /iphone|ipad|ipod|\bios\b/i.test(c.device || '') ? 'ios' : c.device ? 'android' : '';
}

/**
 * Lista de tomas para el panel, de la más nueva a la más antigua. Solo aceptadas y las que ISC rechazó al revisar
 * (reason='review'); nunca lleva nombre ni correo, solo el código S-XXXXX.
 */
function contributionRows({ clips = [], suggestions = [], words = {} }) {
  const sug = Object.fromEntries(suggestions.map(s => [s.rowKey, s.word]));
  return clips.filter(c => c.status === 'accepted' || (c.status === 'rejected' && c.reason === 'review')).map(c => ({
    id: c.rowKey, signer: c.partitionKey, kind: c.kind, label: c.label || c.suggestionId,
    word: c.kind === 'suggestion' ? sug[c.suggestionId] || c.suggestionId : words[c.label] || String(c.label).replace(/_/g, ' '),
    take: c.take, status: c.status, source: clipSource(c), camera: c.camera || '', device: c.device || '',
    durationMs: c.durationMs || 0, fps: c.fps || 0, frames: c.frames || 0, validFrames: c.validFrames || 0,
    imageWidth: c.imageWidth || 0, imageHeight: c.imageHeight || 0, path: c.keypointsPath || '', at: c.committedAt || c.createdAt || '',
  })).sort((a, b) => b.at.localeCompare(a.at));
}

/** Ruta del clip en Blob Storage: organizado en la carpeta de su palabra. */
function clipPath({ kind, label, suggestionId, signerCode, take, uploadId }) {
  const t = String(take).padStart(2, '0');
  const base = kind === 'suggestion'
    ? `sugerencias/${suggestionId}/${signerCode}/${suggestionId}__${signerCode}__t${t}__${uploadId}`
    : `vocabulario/${label}/${signerCode}/${label}__${signerCode}__t${t}__${uploadId}`;
  return { keypoints: base + '.csv' };
}

/**
 * Conteo frente a lo que ya tenemos. Un signante cuenta para una palabra cuando tiene
 * al menos `minTakesPerLabel` tomas no rechazadas. `baselineSigners` viene del conjunto
 * original (data/vocab_baseline.v1.json).
 */
function labelProgress({ baselineSigners = 0, takesBySigner = {} }) {
  const valid = Object.values(takesBySigner).filter(n => n >= RULES.minTakesPerLabel).length;
  const signers = baselineSigners + valid;
  return {
    signers, communitySigners: valid, baselineSigners,
    target: RULES.targetSignersPerLabel,
    pct: Math.min(100, Math.round((signers / RULES.targetSignersPerLabel) * 100)),
    totalTakes: Object.values(takesBySigner).reduce((a, b) => a + b, 0),
  };
}

/** Palabras que la app propone a un signante: primero las que menos signantes tienen. */
/** `vocabulary` = palabras base + palabras de la comunidad aceptadas; las nuevas tienen 0 signantes y salen primero. */
function nextAssignments({ stats, mine = {}, limit = 10, vocabulary = labels }) {
  const order = new Map(vocabulary.map((id, i) => [id, i]));
  return vocabulary
    .filter(id => (mine[id] || 0) < RULES.minTakesPerLabel)
    .map(id => ({ label: id, signers: stats[id]?.signers ?? 0, myTakes: mine[id] || 0 }))
    .sort((a, b) => (b.myTakes > 0) - (a.myTakes > 0) || a.signers - b.signers || order.get(a.label) - order.get(b.label))
    .slice(0, limit)
    .map(a => ({ ...a, takesNeeded: RULES.minTakesPerLabel - a.myTakes }));
}

/** Código de contribuyente: S- + 5 caracteres Crockford base32 (sin I, L, O, U). */
function newSignerCode(rand = Math.random) {
  const A = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
  let s = 'S-';
  for (let i = 0; i < 5; i++) s += A[Math.floor(rand() * A.length)];
  return s;
}

function slugify(word) {
  return word.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_|_$/g, '').slice(0, 30);
}

// --- Vocabulario de la comunidad ---

/**
 * Agrupa las propuestas por palabra (slug) para el panel: cuántas personas distintas la
 * propusieron, cuántas tomas hay y si ya se decidió. `clips` son las tomas aceptadas con
 * kind='suggestion'; `decisions` es { slug: { status, word, decidedAt } } de la tabla Vocabulary.
 */
function aggregateProposals({ suggestions = [], clips = [], decisions = {} }) {
  const bySuggestion = {};
  for (const c of clips) {
    const k = c.suggestionId; if (!k) continue;
    (bySuggestion[k] ||= {})[c.partitionKey] = (bySuggestion[k][c.partitionKey] || 0) + 1;
  }
  const groups = {};
  for (const s of suggestions) {
    if (!s.slug || LABELS.has(s.slug)) continue;
    const g = groups[s.slug] ||= { slug: s.slug, spellings: {}, proposers: new Set(), proposals: 0, takesBy: {}, meanings: [], regions: [], firstAt: s.createdAt, lastAt: s.createdAt, createdAts: [], suggestionIds: [] };
    g.spellings[s.word] = (g.spellings[s.word] || 0) + 1;
    g.proposers.add(s.contributorId);
    g.proposals++;
    g.suggestionIds.push(s.rowKey);
    g.createdAts.push(s.createdAt || '');
    for (const [who, n] of Object.entries(bySuggestion[s.rowKey] || {})) g.takesBy[who] = (g.takesBy[who] || 0) + n;
    if (s.meaning && !g.meanings.includes(s.meaning) && g.meanings.length < 3) g.meanings.push(s.meaning);
    if (s.region && !g.regions.includes(s.region) && g.regions.length < 3) g.regions.push(s.region);
    if (s.createdAt && (!g.firstAt || s.createdAt < g.firstAt)) g.firstAt = s.createdAt;
    if (s.createdAt && (!g.lastAt || s.createdAt > g.lastAt)) g.lastAt = s.createdAt;
  }
  // Palabras aceptadas o descartadas aunque ya no tengan propuestas (p. ej. alguien retiró su participación).
  for (const slug of Object.keys(decisions)) groups[slug] ||= { slug, spellings: {}, proposers: new Set(), proposals: 0, takesBy: {}, meanings: [], regions: [], createdAts: [], suggestionIds: [] };
  return Object.values(groups).map(g => {
    const d = decisions[g.slug];
    const word = d?.word || Object.entries(g.spellings).sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))[0]?.[0] || g.slug.replace(/_/g, ' ');
    const newSinceDecision = d?.decidedAt ? g.createdAts.filter(t => t > d.decidedAt).length : g.proposals;
    const status = d?.status === 'accepted' ? 'accepted' : d?.status === 'rejected' ? 'rejected' : 'pending';
    return {
      slug: g.slug, word, spellings: Object.keys(g.spellings), status, decidedAt: d?.decidedAt || null,
      proposers: g.proposers.size, proposals: g.proposals,
      takes: Object.values(g.takesBy).reduce((a, b) => a + b, 0),
      signersReady: Object.values(g.takesBy).filter(n => n >= RULES.minTakesPerLabel).length,
      meanings: g.meanings, regions: g.regions, firstAt: g.firstAt || null, lastAt: g.lastAt || null,
      newSinceDecision, needsReview: status === 'pending' || (status === 'rejected' && newSinceDecision > 0),
      popular: g.proposers.size >= RULES.reviewMinProposers, suggestionIds: g.suggestionIds,
    };
  }).sort((a, b) => b.proposers - a.proposers || b.signersReady - a.signersReady || b.takes - a.takes || String(b.lastAt).localeCompare(String(a.lastAt)));
}

/** Valida la decisión del panel sobre una palabra propuesta. */
function validateDecision(slug, body) {
  if (!/^[a-z0-9_]{1,30}$/.test(slug || '')) fail('Palabra desconocida.');
  if (LABELS.has(slug)) fail('Esa palabra ya es parte del vocabulario base.');
  const action = body?.action;
  if (!['accept', 'reject', 'reopen'].includes(action)) fail('Acción desconocida.');
  const word = str(body?.word, 40);
  if (word && slugify(word) !== slug) fail('El nombre visible debe ser la misma palabra (puede cambiar acentos o mayúsculas).');
  return { slug, action, word: word || null, note: str(body?.note, 200) || null };
}

/**
 * Catálogo público: vocabulario base (lo que reconoce el modelo publicado) + palabras de la
 * comunidad aceptadas (en aprendizaje hasta que un modelo nuevo las incluya). La app decide qué
 * reconoce con las etiquetas de SU modelo; aquí solo se informa el origen y el avance.
 */
function buildCatalog({ accepted = [], stats = {} }) {
  const row = (id, word, source, extra = {}) => ({ id, word, source, signers: stats[id]?.signers ?? 0, target: RULES.targetSignersPerLabel, ...extra });
  const words = [
    ...labels.map(id => row(id, id.replace(/_/g, ' '), 'base')),
    ...accepted.filter(a => !LABELS.has(a.rowKey)).map(a => row(a.rowKey, a.word || a.rowKey.replace(/_/g, ' '), 'community', { addedAt: a.decidedAt || null })),
  ];
  const community = words.length - labels.length;
  const updatedAt = accepted.map(a => a.decidedAt).filter(Boolean).sort().at(-1) || null;
  return { updatedAt, total: words.length, base: labels.length, community, target: RULES.targetSignersPerLabel, words };
}

/**
 * Calificación anónima de Reconocer: al terminar una frase, la persona marca cada palabra como
 * acertada (✓) o no (✗). Solo viajan ids de palabra, la versión del modelo y la plataforma:
 * nada de imagen, puntos ni cuenta. Sirve para medir qué tan bien reconoce cada palabra en uso real
 * y, con eso, qué tan útil fue cada contribución (ranking por utilidad, no por volumen).
 */
function validateFeedback(body) {
  if (!body || typeof body !== 'object') fail('Solicitud vacía.');
  const modelId = str(body.modelId, 60);
  if (!/^[A-Za-z0-9._-]{1,60}$/.test(modelId)) fail('Versión de modelo inválida.');
  const platform = ['ios', 'android'].includes(body.platform) ? body.platform : fail('Plataforma inválida.');
  const items = Array.isArray(body.items) ? body.items : [];
  if (!items.length || items.length > 30) fail('Califica entre 1 y 30 palabras.');
  const clean = items.map(i => {
    if (!LABELS.has(i?.label)) fail('Palabra desconocida.');
    if (typeof i.correct !== 'boolean') fail('Marca cada palabra como acertada o no.');
    return { label: i.label, correct: i.correct };
  });
  return { modelId, platform, appVersion: str(body.appVersion, 20), items: clean };
}

/** Aciertos por modelo y palabra a partir de las filas de Feedback. Un visitante cuenta una vez por palabra y día. */
function feedbackSummary(rows) {
  const seen = new Set();
  const out = {};
  for (const r of rows) {
    const key = `${r.partitionKey}|${r.label}|${r.v || r.rowKey}|${r.day || ''}`;
    if (seen.has(key)) continue;
    seen.add(key);
    const m = (out[r.partitionKey] ||= {});
    const l = (m[r.label] ||= { ok: 0, total: 0 });
    l.total++; if (r.correct) l.ok++;
  }
  for (const m of Object.values(out)) for (const l of Object.values(m)) l.rate = Math.round((l.ok / l.total) * 1000) / 1000;
  return out;
}

module.exports = { RULES, clipSource, contributionRows, validateFeedback, feedbackSummary, LABELS, labels, InputError, aggregateProposals, validateDecision, buildCatalog, validateRegistration, validateClipRequest, validateKeypointsCsv, clipPath, labelProgress, nextAssignments, newSignerCode, slugify };
