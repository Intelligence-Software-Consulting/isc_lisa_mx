'use strict';
// API con Azure Tables/Blob en memoria para las pruebas de flujo (sin red): handlers reales, almacenamiento falso.
const Module = require('node:module');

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
  const az = fakeAzure(), handlers = {}, routes = {};
  const mods = { ...az, jose: { createRemoteJWKSet: () => ({}), jwtVerify: async () => ({}) }, '@azure/functions': { app: { http: (name, o) => { handlers[name] = o.handler; routes[name] = o; } } } };
  const orig = Module._load;
  Module._load = function (r, ...a) { return mods[r] || orig.call(this, r, ...a); };
  for (const k of Object.keys(require.cache)) if (k.includes('/src/')) delete require.cache[k];
  try {
    const auth = require('../src/shared/auth');
    auth.appPrincipal = async req => ({ provider: 'google', subject: req.who, email: req.who + '@x' }); // sin JWT en pruebas
    for (const f of ['vocabulary', 'clips', 'admin', 'contributors']) require(`../src/functions/${f}`);
  } finally { Module._load = orig; }
  process.env.LISA_STORAGE_CONNECTION = 'DefaultEndpointsProtocol=https;AccountName=x;AccountKey=eA==';
  process.env.LISA_ADMIN_EMAILS = 'admin@iscit.com.mx';
  const call = async (name, { who, body, params = {}, admin, web, method, query = '' } = {}) => {
    const headers = new Map();
    if (admin) headers.set('x-ms-client-principal', Buffer.from(JSON.stringify({ identityProvider: 'aad', userDetails: 'admin@iscit.com.mx', userRoles: ['authenticated'] })).toString('base64'));
    // web: sesión de Google de Static Web Apps + el encabezado propio del sitio.
    if (web) { headers.set('x-ms-client-principal', Buffer.from(JSON.stringify({ identityProvider: 'google', userId: 'x', userDetails: web, userRoles: ['authenticated'] })).toString('base64')); headers.set('x-lisa-web', '1'); }
    const req = { who, params, method: method || (body ? 'POST' : 'GET'), url: 'https://x/api?' + query, headers: { get: k => headers.get(k.toLowerCase()) ?? null }, json: async () => body };
    const r = await handlers[name](req, { error: e => { throw e; } });
    if (r.status >= 400) throw Object.assign(new Error(r.jsonBody.error), { status: r.status });
    return r.jsonBody;
  };
  return { az, call, routes };
}

async function signer(az, code, who) {
  const S = require('../src/shared/store');
  await S.create(S.T.identities, { partitionKey: 'google', rowKey: who, contributorId: code });
  await S.upsert(S.T.contributors, { partitionKey: 'c', rowKey: code, status: 'active', ruta: 'signante', consentVersion: require('../src/shared/logic').RULES.consentVersion });
}
const csvFor = cls => Array.from({ length: 20 }, (_, i) => ['1', cls, String(i), String(i * 33), ...Array(226).fill('0.5')].join(',')).join('\n');

async function recordTake(api, who, body) {
  const t = await api.call('appUploadStart', { who, body: { durationMs: 1500, fps: 30, validFrameRatio: 1, ...body } });
  const clip = [...api.az.tables.Clips.values()].find(c => c.rowKey === t.uploadId);
  api.az.blobs[clip.keypointsPath] = csvFor(body.kind === 'suggestion' ? body.suggestionId : body.label);
  return api.call('appUploadCommit', { who, params: { id: t.uploadId } });
}

module.exports = { loadApi, signer, csvFor, recordTake };
