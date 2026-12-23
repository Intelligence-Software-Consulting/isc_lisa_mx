// Avance público del vocabulario y propuestas de palabras nuevas.
'use strict';
const { app } = require('@azure/functions');
const crypto = require('node:crypto');
const { handler, created, readJson } = require('../shared/http');
const { appPrincipal, webPrincipal, webWritePrincipal, AuthError } = require('../shared/auth');
const { RULES, InputError, slugify, LABELS, buildCatalog } = require('../shared/logic');
const S = require('../shared/store');

// Público y agregado: no expone quién grabó qué.
app.http('vocabularyProgress', { route: 'vocabulary/progress', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async () => {
    const stats = await S.allStats();
    const rows = Object.entries(stats).map(([label, s]) => ({ label, signers: s.signers, target: s.target }));
    const complete = rows.filter(r => r.signers >= r.target).length;
    return { target: RULES.targetSignersPerLabel, minTakes: RULES.minTakesPerLabel, labels: rows, complete, total: rows.length };
  }) });

// Catálogo público: vocabulario base + palabras de la comunidad aceptadas en el panel.
// La app y el sitio lo leen para mostrar el vocabulario sin fijar un número.
app.http('vocabularyCatalog', { route: 'vocabulary/catalog', methods: ['GET'], authLevel: 'anonymous',
  handler: async (req, context) => {
    try {
      const accepted = await S.acceptedWords();
      const body = buildCatalog({ accepted, stats: await S.allStats(accepted) });
      return { status: 200, jsonBody: body, headers: { 'cache-control': 'public, max-age=300' } };
    } catch (e) {
      context.error(e);
      return { status: 500, jsonBody: { error: 'Algo salió mal de nuestro lado. Intenta más tarde.' } };
    }
  } });

const suggestions = (principal, source) => handler(async req => {
    const c = await S.contributorFor(await principal(req));
    if (!c || c.status !== 'active') throw new AuthError('Regístrate como signante para proponer palabras.');
    if (req.method === 'GET') {
      const mine = await S.list(S.T.suggestions, S.odata`PartitionKey eq 's' and contributorId eq ${c.rowKey}`);
      return { suggestions: mine.map(s => ({ id: s.rowKey, word: s.word, status: s.status, createdAt: s.createdAt })) };
    }
    const b = await readJson(req) || {};
    const word = String(b.word || '').trim().slice(0, 40);
    const meaning = String(b.meaning || '').trim().slice(0, 280);
    const region = String(b.region || '').trim().slice(0, 80);
    if (word.length < 2) throw new InputError('Escribe la palabra que quieres proponer.');
    const slug = slugify(word);
    if (LABELS.has(slug)) throw new InputError('Esa palabra ya está en el vocabulario. ¡Puedes grabarla desde tus asignaciones!');
    const decided = await S.get(S.T.vocabulary, 'v', slug);
    if (decided?.status === 'accepted') throw new InputError(`«${decided.word}» ya está en el vocabulario gracias a la comunidad. ¡Búscala y grábala!`);
    const id = `${slug.replace(/_/g, '-')}-${crypto.randomUUID().slice(0, 6)}`.slice(0, 40);
    await S.create(S.T.suggestions, { partitionKey: 's', rowKey: id, word, slug, meaning, region, contributorId: c.rowKey, status: 'pending_takes', source, createdAt: new Date().toISOString() });
    // La app o el sitio suben después 3 tomas con kind='suggestion' y suggestionId=id. Se guardan en sugerencias/{id}/{signante}/.
    return created({ suggestionId: id, minTakes: RULES.minTakesPerLabel });
  });
app.http('appSuggest', { route: 'app/suggestions', methods: ['POST', 'GET'], authLevel: 'anonymous', handler: suggestions(appPrincipal, 'app') });
app.http('webSuggest', { route: 'web/suggestions', methods: ['POST', 'GET'], authLevel: 'anonymous',
  handler: suggestions(req => (req.method === 'GET' ? webPrincipal(req) : webWritePrincipal(req)), 'web') });
