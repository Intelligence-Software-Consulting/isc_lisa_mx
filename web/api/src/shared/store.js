// Acceso a Azure Table Storage y Blob Storage (región recomendada: México Central).
'use strict';
const { TableClient, odata } = require('@azure/data-tables');
const { BlobServiceClient, BlobSASPermissions, generateBlobSASQueryParameters, StorageSharedKeyCredential } = require('@azure/storage-blob');
const { labelProgress, RULES, LABELS, labels } = require('./logic');
const baseline = require('../../data/vocab_baseline.v1.json').labels;

const conn = () => process.env.LISA_STORAGE_CONNECTION;
const isLocal = () => /UseDevelopmentStorage|=http:\/\/(127\.0\.0\.1|localhost)/.test(conn());
const cache = {};
async function table(name) {
  if (!cache[name]) {
    const t = TableClient.fromConnectionString(conn(), name, { allowInsecureConnection: isLocal() });
    await t.createTable().catch(e => { if (e.statusCode !== 409) throw e; });
    cache[name] = t;
  }
  return cache[name];
}
const T = { identities: 'Identities', contributors: 'Contributors', consents: 'Consents', clips: 'Clips', takes: 'LabelTakes', stats: 'LabelStats', suggestions: 'Suggestions', events: 'Events', donations: 'Donations', vocabulary: 'Vocabulary', feedback: 'Feedback' };
// Feedback: PK = modelId, RK = ms_aleatorio_i; label, correct, platform, appVersion, day, v (hash diario del visitante, sin IP).
// Vocabulary: PK 'v', RK slug. Decisión del panel sobre palabras propuestas por la comunidad:
// word (nombre visible), status accepted|rejected, decidedAt, decidedBy, note, proposersAtDecision, migratedClips.
// Donations: PK 'd', RK id del pago; channel web|ios|android, amountMxn, status paid|refunded|test, refundedMxn?, provider, createdAt.
// La escribe el webhook de Stripe (functions/donations.js). Los apoyos de las apps se consultan en App Store Connect y Play Console.

async function get(name, pk, rk) {
  try { return await (await table(name)).getEntity(pk, rk); } catch (e) { if (e.statusCode === 404) return null; throw e; }
}
async function upsert(name, entity) { await (await table(name)).upsertEntity(entity, 'Merge'); }
async function create(name, entity) { await (await table(name)).createEntity(entity); }
async function list(name, filter) {
  const out = [];
  for await (const e of (await table(name)).listEntities(filter ? { queryOptions: { filter } } : undefined)) out.push(e);
  return out;
}

// --- Contribuyentes ---
async function contributorFor(principal) {
  const id = await get(T.identities, principal.provider, principal.subject);
  return id ? get(T.contributors, 'c', id.contributorId) : null;
}

async function recordConsents(contributorId, consents, channel) {
  const now = new Date().toISOString();
  for (const [id, c] of Object.entries(consents)) {
    await create(T.consents, { partitionKey: contributorId, rowKey: `${now}_${id}`, consentId: id, granted: c.granted, version: c.version, channel });
  }
}

// --- Clips ---
function container() {
  return BlobServiceClient.fromConnectionString(conn()).getContainerClient(process.env.LISA_CLIPS_CONTAINER || 'lisa-contrib');
}

/** URL de subida de un solo uso (crear y escribir), válida 15 minutos, para una ruta exacta. */
function uploadUrl(blobName) {
  const c = container();
  const cred = c.credential;
  if (!(cred instanceof StorageSharedKeyCredential)) throw new Error('LISA_STORAGE_CONNECTION debe incluir AccountKey para firmar SAS.');
  const sas = generateBlobSASQueryParameters({
    containerName: c.containerName, blobName,
    permissions: BlobSASPermissions.parse('cw'),
    startsOn: new Date(Date.now() - 60_000), expiresOn: new Date(Date.now() + 15 * 60_000),
    protocol: isLocal() ? undefined : 'https',
  }, cred).toString();
  return `${c.getBlockBlobClient(blobName).url}?${sas}`;
}
async function blobSize(blobName) {
  try { return (await container().getBlockBlobClient(blobName).getProperties()).contentLength; } catch (e) { if (e.statusCode === 404) return null; throw e; }
}
/** Lee un blob pequeño como texto (el CSV de puntos, ≤ 1 MB) para validarlo antes de aceptarlo. */
async function readBlobText(blobName, maxBytes) {
  const b = container().getBlockBlobClient(blobName);
  const props = await b.getProperties().catch(e => { if (e.statusCode === 404) return null; throw e; });
  if (!props || !props.contentLength || props.contentLength > maxBytes) return { size: props?.contentLength || 0, text: null };
  return { size: props.contentLength, text: (await b.downloadToBuffer()).toString('utf8') };
}
async function writeBlobText(blobName, text) {
  const data = Buffer.from(text, 'utf8');
  await container().getBlockBlobClient(blobName).uploadData(data, { blobHTTPHeaders: { blobContentType: 'text/csv' } });
  return data.length;
}
async function deleteBlob(blobName) { await container().getBlockBlobClient(blobName).deleteIfExists(); }
/** Espacio real ocupado en el contenedor de clips (CSV de puntos corporales; ya no hay video), recorriendo hasta 200 mil blobs. */
async function containerBytes(limit = 200000) {
  let bytes = 0, n = 0;
  for await (const b of container().listBlobsFlat()) { bytes += b.properties.contentLength || 0; if (++n >= limit) break; }
  return bytes;
}

// --- Conteo por palabra ---
async function myTakes(contributorId) {
  const rows = await list(T.takes, odata`RowKey eq ${contributorId}`);
  return Object.fromEntries(rows.map(r => [r.partitionKey, r.validTakes]));
}
async function addTake(label, contributorId, delta) {
  const t = await table(T.takes);
  for (let i = 0; i < 5; i++) {
    const cur = await get(T.takes, label, contributorId);
    const validTakes = Math.max(0, (cur?.validTakes || 0) + delta);
    try {
      if (cur) await t.updateEntity({ partitionKey: label, rowKey: contributorId, validTakes }, 'Merge', { etag: cur.etag });
      else await t.createEntity({ partitionKey: label, rowKey: contributorId, validTakes });
      break;
    } catch (e) { if (![409, 412].includes(e.statusCode)) throw e; }
  }
  return refreshStats(label);
}
async function refreshStats(label) {
  const rows = await list(T.takes, odata`PartitionKey eq ${label}`);
  const p = labelProgress({ baselineSigners: baseline[label]?.signers || 0, takesBySigner: Object.fromEntries(rows.map(r => [r.rowKey, r.validTakes])) });
  await upsert(T.stats, { partitionKey: 'label', rowKey: label, ...p });
  return p;
}
async function allStats(accepted) {
  accepted ||= await acceptedWords();
  const rows = await list(T.stats, odata`PartitionKey eq 'label'`);
  const out = {};
  for (const [id, b] of Object.entries(baseline)) out[id] = { signers: b.signers, baselineSigners: b.signers, communitySigners: 0, target: RULES.targetSignersPerLabel, totalTakes: 0 };
  for (const a of accepted) out[a.rowKey] ||= { signers: 0, baselineSigners: 0, communitySigners: 0, target: RULES.targetSignersPerLabel, totalTakes: 0 };
  // Solo palabras vigentes: base + aceptadas (una palabra descartada después no se cuenta).
  for (const r of rows) if (out[r.rowKey]) out[r.rowKey] = { signers: r.signers, baselineSigners: r.baselineSigners, communitySigners: r.communitySigners, target: r.target, totalTakes: r.totalTakes };
  return out;
}

// --- Vocabulario de la comunidad ---
async function vocabularyDecisions() { return list(T.vocabulary, odata`PartitionKey eq 'v'`); }
async function acceptedWords() { return (await vocabularyDecisions()).filter(r => r.status === 'accepted'); }
/** Palabras que se pueden grabar: las del modelo base + las aceptadas, en ese orden. */
async function vocabulary(accepted) {
  accepted ||= await acceptedWords();
  const community = accepted.map(a => a.rowKey).filter(id => !LABELS.has(id));
  const ids = [...labels, ...community];
  // En las asignaciones, a igual número de signantes, primero las palabras nuevas de la comunidad.
  return { ids, set: new Set(ids), accepted, assignmentOrder: [...community, ...labels] };
}

module.exports = { T, get, upsert, create, list, odata, contributorFor, recordConsents, uploadUrl, blobSize, readBlobText, writeBlobText, deleteBlob, containerBytes, myTakes, addTake, allStats, vocabularyDecisions, acceptedWords, vocabulary };
