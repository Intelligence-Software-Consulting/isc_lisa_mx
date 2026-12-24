// Rutas bajo /api/panel/: Azure Functions reserva el prefijo "admin" y no registra rutas que empiecen así.
// Panel de administración: métricas agregadas. Solo cuentas Microsoft de ISC listadas en LISA_ADMIN_EMAILS.
// El tenant lo fija openIdIssuer en staticwebapp.config.json (solo cuentas de ISC pueden iniciar sesión con Microsoft).
'use strict';
const { app } = require('@azure/functions');
const { handler, readJson } = require('../shared/http');
const { contributionRows, aggregateProposals, validateDecision, clipPath, RULES, InputError } = require('../shared/logic');
const { isAdmin, summarize } = require('../shared/metrics');
const { config: paymentsConfig } = require('../shared/payments');
const S = require('../shared/store');

class Forbidden extends Error { constructor(who) { super(`Esta cuenta (${who || 'sin sesión'}) no está en la lista de administradores de ISC.`); this.status = 403; } }
function requireAdmin(req) {
  // staticwebapp.config.json exige sesión en /api/panel/*; aquí se decide quién es administrador.
  const raw = req.headers.get('x-ms-client-principal');
  const p = raw ? JSON.parse(Buffer.from(raw, 'base64').toString('utf8')) : null;
  if (!isAdmin(p, { adminEmails: process.env.LISA_ADMIN_EMAILS })) throw new Forbidden(p?.userDetails);
  return p;
}

app.http('adminSummary', { route: 'panel/summary', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async req => {
    const p = requireAdmin(req);
    const days = [7, 30, 90, 365].includes(Number(new URL(req.url).searchParams.get('days'))) ? Number(new URL(req.url).searchParams.get('days')) : 30;
    const since = new Date(Date.now() - (days - 1) * 86400000).toISOString().slice(0, 10);
    const [events, contributors, clips, donations, labelStats, storageBytes] = await Promise.all([
      S.list(S.T.events, S.odata`PartitionKey ge ${since}`),
      S.list(S.T.contributors, S.odata`PartitionKey eq 'c'`),
      S.list(S.T.clips),
      S.list(S.T.donations),
      S.allStats(),
      S.containerBytes().catch(() => null),
    ]);
    return { ...summarize({ days, events, contributors, clips, donations, labelStats, storageBytes, paymentsLive: paymentsConfig().live }), viewer: p.userDetails };
  }) });

// --- Vocabulario propuesto por la comunidad ---
// Nube de palabras + tabla de revisión. Se revisa cada cierto tiempo: lo aceptado aparece en el catálogo
// de la app (GET /api/vocabulary/catalog) y entra a las asignaciones para juntar tomas de más signantes.

async function proposalsData() {
  const [suggestions, clips, decided] = await Promise.all([
    S.list(S.T.suggestions, S.odata`PartitionKey eq 's'`),
    S.list(S.T.clips, S.odata`kind eq 'suggestion' and status eq 'accepted'`),
    S.vocabularyDecisions(),
  ]);
  const decisions = Object.fromEntries(decided.map(d => [d.rowKey, d]));
  const rows = aggregateProposals({ suggestions, clips, decisions });
  const lastReviewAt = decided.map(d => d.decidedAt).filter(Boolean).sort().at(-1) || null;
  return {
    rows: rows.map(({ suggestionIds, ...r }) => r),
    lastReviewAt,
    newSinceReview: suggestions.filter(s => !lastReviewAt || (s.createdAt || '') > lastReviewAt).length,
    accepted: decided.filter(d => d.status === 'accepted').length,
    reviewMinProposers: RULES.reviewMinProposers, minTakes: RULES.minTakesPerLabel,
    _suggestions: suggestions,
  };
}

app.http('adminProposals', { route: 'panel/proposals', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async req => {
    requireAdmin(req);
    const { _suggestions, ...d } = await proposalsData();
    return d;
  }) });

/**
 * Pasa las tomas grabadas como propuesta a la carpeta de la palabra (vocabulario/{slug}/...),
 * con la columna CLASSIFICATION ya con el slug, para que cuenten en el avance y el pipeline las baje.
 * Es idempotente: solo toca tomas que siguen con kind='suggestion'.
 */
async function migrateSuggestionTakes(slug, suggestions) {
  const credit = {};
  let moved = 0;
  for (const sug of suggestions) {
    const clips = await S.list(S.T.clips, S.odata`suggestionId eq ${sug.rowKey} and kind eq 'suggestion' and status eq 'accepted'`);
    for (const clip of clips) {
      const { text } = await S.readBlobText(clip.keypointsPath, RULES.maxKeypointsBytes);
      if (!text) continue;
      const csv = text.split(/\r?\n/).filter(l => l.length).map(l => { const c = l.split(','); c[1] = slug; return c.join(','); }).join('\n') + '\n';
      const path = clipPath({ kind: 'vocabulary', label: slug, signerCode: clip.partitionKey, take: clip.take, uploadId: clip.rowKey }).keypoints;
      const bytes = await S.writeBlobText(path, csv);
      await S.upsert(S.T.clips, { partitionKey: clip.partitionKey, rowKey: clip.rowKey, kind: 'vocabulary', label: slug, keypointsPath: path, bytes, migratedFrom: clip.keypointsPath, migratedAt: new Date().toISOString() });
      await S.deleteBlob(clip.keypointsPath);
      credit[clip.partitionKey] = (credit[clip.partitionKey] || 0) + 1;
      moved++;
    }
  }
  for (const [who, n] of Object.entries(credit)) await S.addTake(slug, who, n);
  return moved;
}

app.http('adminProposalDecision', { route: 'panel/proposals/{slug}/decision', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => {
    const p = requireAdmin(req);
    const d = validateDecision(req.params.slug, await readJson(req));
    const [current, suggestions] = await Promise.all([
      S.get(S.T.vocabulary, 'v', d.slug),
      S.list(S.T.suggestions, S.odata`PartitionKey eq 's' and slug eq ${d.slug}`),
    ]);
    if (!current && !suggestions.length) throw Object.assign(new InputError('No hay propuestas de esa palabra.'), { status: 404 });
    const now = new Date().toISOString();
    const spell = {}; for (const s of suggestions) spell[s.word] = (spell[s.word] || 0) + 1;
    const word = d.word || current?.word || Object.entries(spell).sort((a, b) => b[1] - a[1])[0]?.[0] || d.slug.replace(/_/g, ' ');
    const status = { accept: 'accepted', reject: 'rejected', reopen: 'pending' }[d.action];
    await S.upsert(S.T.vocabulary, { partitionKey: 'v', rowKey: d.slug, word, status, decidedAt: now, decidedBy: p.userDetails || '', note: d.note || '',
      proposersAtDecision: new Set(suggestions.map(s => s.contributorId)).size });
    let migrated = 0;
    if (status === 'accepted') migrated = await migrateSuggestionTakes(d.slug, suggestions);
    const sugStatus = { accepted: 'accepted', rejected: 'rejected', pending: 'review' }[status];
    for (const s of suggestions) await S.upsert(S.T.suggestions, { partitionKey: 's', rowKey: s.rowKey, status: sugStatus, acceptedSlug: status === 'accepted' ? d.slug : '' });
    if (migrated) await S.upsert(S.T.vocabulary, { partitionKey: 'v', rowKey: d.slug, migratedClips: (current?.migratedClips || 0) + migrated });
    return { slug: d.slug, word, status, migratedTakes: migrated };
  }) });

// --- Contribuciones: archivos de puntos que llegan de iPhone, Android y la web ---
// El panel solo ve puntos y el código S-XXXXX; el entrenamiento corre aparte (ml/pipeline) y omite lo que aquí se rechace.

app.http('adminContributions', { route: 'panel/contributions', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async req => {
    requireAdmin(req);
    const [clips, suggestions, decided] = await Promise.all([
      S.list(S.T.clips), S.list(S.T.suggestions, S.odata`PartitionKey eq 's'`), S.vocabularyDecisions(),
    ]);
    const words = Object.fromEntries(decided.map(d => [d.rowKey, d.word]));
    return { rows: contributionRows({ clips, suggestions, words }), minTakes: RULES.minTakesPerLabel };
  }) });

async function findTake(req) {
  const clip = await S.get(S.T.clips, req.params.signer, req.params.id);
  if (!clip || !(clip.status === 'accepted' || (clip.status === 'rejected' && clip.reason === 'review'))) throw Object.assign(new InputError('No encontramos esa toma.'), { status: 404 });
  return clip;
}

/** Puntos de una toma, para ver su animación en el panel. */
app.http('adminTakePoints', { route: 'panel/contributions/{signer}/{id}/points', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async req => {
    requireAdmin(req);
    const clip = await findTake(req);
    const { text } = await S.readBlobText(clip.keypointsPath || '', RULES.maxKeypointsBytes);
    if (!text) throw Object.assign(new InputError('Esta toma no tiene archivo de puntos.'), { status: 404 });
    return { csv: text };
  }) });

/** Rechazar una toma que no corresponde a la palabra (deja de contar y el pipeline la omite) o restaurarla. */
app.http('adminTakeReview', { route: 'panel/contributions/{signer}/{id}/review', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => {
    const p = requireAdmin(req);
    const action = (await readJson(req))?.action;
    if (!['reject', 'restore'].includes(action)) throw new InputError('Acción desconocida.');
    const clip = await findTake(req);
    const status = action === 'reject' ? 'rejected' : 'accepted';
    if (clip.status === status) return { id: clip.rowKey, status };
    if (status === 'accepted') {
      const same = await S.list(S.T.clips, S.odata`PartitionKey eq ${clip.partitionKey} and status eq 'accepted'`);
      if (same.filter(c => c.kind === clip.kind && c.label === clip.label && c.suggestionId === clip.suggestionId).length >= RULES.maxTakesPerLabel)
        throw new InputError(`Esta persona ya tiene ${RULES.maxTakesPerLabel} tomas de esa palabra.`);
    }
    await S.upsert(S.T.clips, { partitionKey: clip.partitionKey, rowKey: clip.rowKey, status, reason: status === 'rejected' ? 'review' : '', reviewedBy: p.userDetails || '', reviewedAt: new Date().toISOString() });
    if (clip.kind === 'vocabulary') await S.addTake(clip.label, clip.partitionKey, status === 'accepted' ? +1 : -1);
    return { id: clip.rowKey, status };
  }) });
