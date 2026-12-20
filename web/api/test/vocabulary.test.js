'use strict';
// Vocabulario de la comunidad: propuestas -> revisión en el panel -> catálogo y asignaciones.
// Las pruebas de flujo usan Azure Tables/Blob en memoria (sin red) y los handlers reales.
const test = require('node:test');
const assert = require('node:assert/strict');
const Module = require('node:module');
const L = require('../src/shared/logic');

// ---------- Reglas puras ----------
const sug = (rowKey, word, contributorId, createdAt, extra = {}) => ({ rowKey, word, slug: L.slugify(word), contributorId, createdAt, ...extra });

test('las propuestas se agrupan por palabra y se ordenan por personas distintas', () => {
  const rows = L.aggregateProposals({
    suggestions: [
      sug('tamal-1', 'Tamal', 'S-A', '2026-12-01', { meaning: 'comida' }), sug('tamal-2', 'tamal', 'S-B', '2026-12-02'),
      sug('tamal-3', 'Tamal', 'S-B', '2026-12-03'), sug('tamal-4', 'tamal', 'S-C', '2026-12-04', { region: 'CDMX' }),
      sug('metro-1', 'Metro', 'S-A', '2026-12-05'),
      sug('hosp-1', 'Hospital', 'S-A', '2026-12-05'), // ya es del vocabulario base: no cuenta
    ],
    clips: [{ partitionKey: 'S-A', suggestionId: 'tamal-1' }, { partitionKey: 'S-A', suggestionId: 'tamal-1' }, { partitionKey: 'S-A', suggestionId: 'tamal-1' }, { partitionKey: 'S-B', suggestionId: 'tamal-2' }],
  });
  assert.deepEqual(rows.map(r => r.slug), ['tamal', 'metro']);
  const t = rows[0];
  assert.equal(t.proposers, 3); assert.equal(t.proposals, 4); assert.equal(t.takes, 4); assert.equal(t.signersReady, 1);
  assert.equal(t.popular, true); assert.equal(t.status, 'pending'); assert.equal(t.needsReview, true);
  assert.deepEqual(t.meanings, ['comida']); assert.deepEqual(t.regions, ['CDMX']);
});

test('una palabra descartada vuelve a revisión solo si llegan propuestas nuevas', () => {
  const suggestions = [sug('m-1', 'Metro', 'S-A', '2026-12-01'), sug('m-2', 'Metro', 'S-B', '2026-12-10')];
  const r1 = L.aggregateProposals({ suggestions: suggestions.slice(0, 1), decisions: { metro: { status: 'rejected', decidedAt: '2026-12-05' } } })[0];
  assert.equal(r1.needsReview, false);
  const r2 = L.aggregateProposals({ suggestions, decisions: { metro: { status: 'rejected', decidedAt: '2026-12-05' } } })[0];
  assert.equal(r2.newSinceDecision, 1); assert.equal(r2.needsReview, true);
});

test('decisión del panel: valida acción, palabra base y nombre visible', () => {
  assert.deepEqual(L.validateDecision('tamal', { action: 'accept', word: 'Tamal' }), { slug: 'tamal', action: 'accept', word: 'Tamal', note: null });
  assert.throws(() => L.validateDecision('hospital', { action: 'accept' }), /vocabulario base/);
  assert.throws(() => L.validateDecision('tamal', { action: 'borrar' }), /Acción/);
  assert.throws(() => L.validateDecision('tamal', { action: 'accept', word: 'Tortilla' }), /misma palabra/);
  assert.throws(() => L.validateDecision('../x', { action: 'accept' }), /desconocida/);
});

test('catálogo: base + comunidad, sin fijar un número', () => {
  const c = L.buildCatalog({ accepted: [{ rowKey: 'tamal', word: 'Tamal', decidedAt: '2026-12-20T10:00:00Z' }], stats: { tamal: { signers: 2 } } });
  assert.equal(c.total, L.labels.length + 1); assert.equal(c.community, 1);
  const t = c.words.at(-1);
  assert.deepEqual(t, { id: 'tamal', word: 'Tamal', source: 'community', signers: 2, target: 10, addedAt: '2026-12-20T10:00:00Z' });
  assert.equal(c.updatedAt, '2026-12-20T10:00:00Z');
});

test('las palabras aceptadas se pueden grabar y salen primero en las asignaciones', () => {
  const vocabulary = [...L.labels, 'tamal'];
  const stats = Object.fromEntries(L.labels.map(id => [id, { signers: 1 }]));
  assert.equal(L.nextAssignments({ stats, vocabulary, limit: 3 })[0].label, 'tamal');
  const req = { kind: 'vocabulary', label: 'tamal', durationMs: 1500, fps: 30, validFrameRatio: 1 };
  assert.throws(() => L.validateClipRequest(req), /desconocida/);
  assert.equal(L.validateClipRequest(req, { knownLabels: new Set(vocabulary) }).label, 'tamal');
});

// ---------- Flujo con Azure en memoria ----------
function fakeAzure() {
  const tables = {}, blobs = {};
  const q = v => `'${String(v).replace(/'/g, "''")}'`;
  const odata = (strs, ...vals) => strs.reduce((a, s, i) => a + s + (i < vals.length ? q(vals[i]) : ''), '');
  const key = { PartitionKey: 'partitionKey', RowKey: 'rowKey' };
  const matches = (e, filter) => !filter || filter.split(' and ').every(c => {
    const m = c.match(/^(\w+) (eq|ge) '(.*)'$/); if (!m) throw new Error('filtro no soportado: ' + c);
    const v = e[key[m[1]] || m[1]]; return m[2] === 'eq' ? String(v) === m[3] : String(v) >= m[3];
  });
  let etag = 0;
  class TableClient {
    static fromConnectionString(_c, name) { return new TableClient(name); }
    constructor(name) { this.rows = tables[name] ||= new Map(); }
    async createTable() {}
    async getEntity(pk, rk) { const e = this.rows.get(pk + '|' + rk); if (!e) throw Object.assign(new Error('nf'), { statusCode: 404 }); return { ...e }; }
    async createEntity(e) { const k = e.partitionKey + '|' + e.rowKey; if (this.rows.has(k)) throw Object.assign(new Error('c'), { statusCode: 409 }); this.rows.set(k, { ...e, etag: ++etag }); }
    async upsertEntity(e) { const k = e.partitionKey + '|' + e.rowKey; this.rows.set(k, { ...(this.rows.get(k) || {}), ...e, etag: ++etag }); }
    async updateEntity(e, _m, o) { const k = e.partitionKey + '|' + e.rowKey; if (this.rows.get(k)?.etag !== o.etag) throw Object.assign(new Error('p'), { statusCode: 412 }); await this.upsertEntity(e); }
    async *listEntities(o) { for (const e of [...this.rows.values()]) if (matches(e, o?.queryOptions?.filter)) yield { ...e }; }
  }
  class StorageSharedKeyCredential {}
  const blobClient = name => ({
    url: 'https://fake/' + name,
    async getProperties() { if (!(name in blobs)) throw Object.assign(new Error('nf'), { statusCode: 404 }); return { contentLength: blobs[name].length }; },
    async downloadToBuffer() { return Buffer.from(blobs[name]); },
    async uploadData(d) { blobs[name] = d.toString('utf8'); },
    async deleteIfExists() { delete blobs[name]; },
  });
  const containerClient = { containerName: 'c', credential: new StorageSharedKeyCredential(), getBlockBlobClient: blobClient, async *listBlobsFlat() {} };
  return {
    tables, blobs,
    '@azure/data-tables': { TableClient, odata },
    '@azure/storage-blob': { BlobServiceClient: { fromConnectionString: () => ({ getContainerClient: () => containerClient }) }, StorageSharedKeyCredential, BlobSASPermissions: { parse: () => ({}) }, generateBlobSASQueryParameters: () => 'sas' },
  };
}

function loadApi() {
  const az = fakeAzure(), handlers = {};
  const mods = { ...az, jose: { createRemoteJWKSet: () => ({}), jwtVerify: async () => ({}) }, '@azure/functions': { app: { http: (name, o) => { handlers[name] = o.handler; } } } };
  const orig = Module._load;
  Module._load = function (r, ...a) { return mods[r] || orig.call(this, r, ...a); };
  for (const k of Object.keys(require.cache)) if (k.includes('/src/')) delete require.cache[k];
  try {
    const auth = require('../src/shared/auth');
    auth.appPrincipal = async req => ({ provider: 'google', subject: req.who, email: req.who + '@x' }); // sin JWT en pruebas
    for (const f of ['vocabulary', 'clips', 'admin']) require(`../src/functions/${f}`);
  } finally { Module._load = orig; }
  process.env.LISA_STORAGE_CONNECTION = 'DefaultEndpointsProtocol=https;AccountName=x;AccountKey=eA==';
  process.env.LISA_ADMIN_EMAILS = 'admin@iscit.com.mx';
  const call = async (name, { who, body, params = {}, admin, query = '' } = {}) => {
    const headers = new Map();
    if (admin) headers.set('x-ms-client-principal', Buffer.from(JSON.stringify({ identityProvider: 'aad', userDetails: 'admin@iscit.com.mx', userRoles: ['authenticated'] })).toString('base64'));
    const req = { who, params, method: body ? 'POST' : 'GET', url: 'https://x/api?' + query, headers: { get: k => headers.get(k.toLowerCase()) ?? null }, json: async () => body };
    const r = await handlers[name](req, { error: e => { throw e; } });
    if (r.status >= 400) throw Object.assign(new Error(r.jsonBody.error), { status: r.status });
    return r.jsonBody;
  };
  return { az, call };
}

async function signer(az, code, who) {
  const S = require('../src/shared/store');
  await S.create(S.T.identities, { partitionKey: 'google', rowKey: who, contributorId: code });
  await S.upsert(S.T.contributors, { partitionKey: 'c', rowKey: code, status: 'active', ruta: 'signante', consentVersion: L.RULES.consentVersion });
}
const csvFor = cls => Array.from({ length: 20 }, (_, i) => ['1', cls, String(i), String(i * 33), ...Array(226).fill('0.5')].join(',')).join('\n');

async function recordTake(api, who, body) {
  const t = await api.call('appUploadStart', { who, body: { durationMs: 1500, fps: 30, validFrameRatio: 1, ...body } });
  const clip = [...api.az.tables.Clips.values()].find(c => c.rowKey === t.uploadId);
  api.az.blobs[clip.keypointsPath] = csvFor(body.kind === 'suggestion' ? body.suggestionId : body.label);
  return api.call('appUploadCommit', { who, params: { id: t.uploadId } });
}

test('flujo: proponer, revisar en el panel, aceptar y grabar la palabra nueva', async () => {
  const api = loadApi();
  await signer(api.az, 'S-AAAAA', 'ana'); await signer(api.az, 'S-BBBBB', 'beto'); await signer(api.az, 'S-CCCCC', 'caro');

  const p1 = await api.call('appSuggest', { who: 'ana', body: { word: 'Tamal', meaning: 'comida' } });
  for (let i = 0; i < 3; i++) await recordTake(api, 'ana', { kind: 'suggestion', suggestionId: p1.suggestionId });
  await api.call('appSuggest', { who: 'beto', body: { word: 'tamal' } });
  await api.call('appSuggest', { who: 'beto', body: { word: 'Metro' } });

  await assert.rejects(api.call('adminProposals', {}), /administradores/);
  const before = await api.call('adminProposals', { admin: true });
  assert.deepEqual(before.rows.map(r => [r.slug, r.proposers, r.takes]), [['tamal', 2, 3], ['metro', 1, 0]]);
  assert.equal(before.lastReviewAt, null); assert.equal(before.newSinceReview, 3);
  assert.ok(!('contributorId' in before.rows[0]) && !('suggestionIds' in before.rows[0]));

  // Aún no está en el catálogo ni se puede grabar como palabra.
  assert.equal((await api.call('vocabularyCatalog')).community, 0);
  await assert.rejects(recordTake(api, 'caro', { kind: 'vocabulary', label: 'tamal' }), /desconocida/);

  const r = await api.call('adminProposalDecision', { admin: true, params: { slug: 'tamal' }, body: { action: 'accept', word: 'Tamal' } });
  assert.equal(r.status, 'accepted'); assert.equal(r.migratedTakes, 3);
  await api.call('adminProposalDecision', { admin: true, params: { slug: 'metro' }, body: { action: 'reject' } });

  // Las tomas de la propuesta pasan a vocabulario/tamal con CLASSIFICATION = tamal y cuentan para Ana.
  const moved = Object.keys(api.az.blobs).filter(k => k.startsWith('vocabulario/tamal/S-AAAAA/'));
  assert.equal(moved.length, 3);
  assert.equal(Object.keys(api.az.blobs).filter(k => k.startsWith('sugerencias/')).length, 0);
  assert.equal(api.az.blobs[moved[0]].split('\n')[0].split(',')[1], 'tamal');

  const cat = await api.call('vocabularyCatalog');
  assert.equal(cat.community, 1);
  assert.deepEqual(cat.words.find(w => w.id === 'tamal'), { id: 'tamal', word: 'Tamal', source: 'community', signers: 1, target: 10, addedAt: cat.updatedAt });
  assert.equal(cat.words.find(w => w.id === 'metro'), undefined);

  // Caro recibe "tamal" primero en sus asignaciones y la puede grabar como palabra normal.
  const a = await api.call('appAssignments', { who: 'caro' });
  assert.equal(a.assignments[0].label, 'tamal');
  await recordTake(api, 'caro', { kind: 'vocabulary', label: 'tamal' });
  await assert.rejects(api.call('appSuggest', { who: 'caro', body: { word: 'TAMAL' } }), /ya está en el vocabulario/);

  // Re-aceptar no duplica tomas; el panel ya no la pide revisar.
  assert.equal((await api.call('adminProposalDecision', { admin: true, params: { slug: 'tamal' }, body: { action: 'accept' } })).migratedTakes, 0);
  const after = await api.call('adminProposals', { admin: true });
  assert.deepEqual(after.rows.filter(r => r.needsReview).map(r => r.slug), []);
  assert.equal(after.accepted, 1); assert.equal(after.newSinceReview, 0);
  const progress = await api.call('vocabularyProgress');
  assert.equal(progress.total, L.labels.length + 1);
});
