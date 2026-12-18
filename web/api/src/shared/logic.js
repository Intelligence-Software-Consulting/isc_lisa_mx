// Reglas de negocio puras (sin Azure) para poder probarlas con `node --test`.
// Contrato compartido con iOS y Android: contracts/contribution_contract.v1.json
'use strict';

const labels = require('../../data/labels.v1.json').labels.map(l => l.id);
const LABELS = new Set(labels);

const RULES = Object.freeze({
  minTakesPerLabel: 3,        // tomas válidas por signante y palabra
  maxTakesPerLabel: 6,        // tope para no sesgar el conjunto hacia una sola persona
  targetSignersPerLabel: 10,  // meta comunitaria por palabra
  minDurationMs: 800,
  maxDurationMs: 4000,
  minFps: 24,
  minValidFrameRatio: 0.8,    // cuadros con pose + al menos una mano (igual que el filtro de entrenamiento)
  consentVersion: '2026-12-18',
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
    monto: ['20', '50', '100', 'otro'].includes(String(p.monto)) ? String(p.monto) : null,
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
function validateClipRequest(req, { takesSoFar = 0 } = {}) {
  const kind = req?.kind === 'suggestion' ? 'suggestion' : 'vocabulary';
  if (kind === 'vocabulary' && !LABELS.has(req.label)) fail('Palabra desconocida.');
  if (kind === 'suggestion' && !/^[a-z0-9-]{6,40}$/.test(req.suggestionId || '')) fail('Propuesta desconocida.');
  const d = Number(req.durationMs), fps = Number(req.fps), r = Number(req.validFrameRatio);
  if (!(d >= RULES.minDurationMs && d <= RULES.maxDurationMs)) fail('La toma debe durar entre 0.8 y 4 segundos.');
  if (!(fps >= RULES.minFps)) fail('La cámara debe grabar al menos a 24 cuadros por segundo.');
  if (!(r >= RULES.minValidFrameRatio)) fail('No se vio bien el cuerpo o las manos en la toma.');
  if (takesSoFar >= RULES.maxTakesPerLabel) fail('Ya tienes suficientes tomas de esta palabra. ¡Gracias!');
  return { kind, label: req.label, suggestionId: req.suggestionId, take: takesSoFar + 1, durationMs: d, fps, validFrameRatio: r };
}

/** Ruta del clip en Blob Storage: organizado en la carpeta de su palabra. */
function clipPath({ kind, label, suggestionId, signerCode, take, uploadId }) {
  const t = String(take).padStart(2, '0');
  const base = kind === 'suggestion'
    ? `sugerencias/${suggestionId}/${signerCode}/${suggestionId}__${signerCode}__t${t}__${uploadId}`
    : `vocabulario/${label}/${signerCode}/${label}__${signerCode}__t${t}__${uploadId}`;
  return { video: base + '.mp4', keypoints: base + '.keypoints.json' };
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
function nextAssignments({ stats, mine = {}, limit = 10 }) {
  return labels
    .filter(id => (mine[id] || 0) < RULES.minTakesPerLabel)
    .map(id => ({ label: id, signers: stats[id]?.signers ?? 0, myTakes: mine[id] || 0 }))
    .sort((a, b) => (b.myTakes > 0) - (a.myTakes > 0) || a.signers - b.signers || labels.indexOf(a.label) - labels.indexOf(b.label))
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

module.exports = { RULES, LABELS, labels, InputError, validateRegistration, validateClipRequest, clipPath, labelProgress, nextAssignments, newSignerCode, slugify };
