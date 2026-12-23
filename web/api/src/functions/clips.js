// Grabación desde la app y desde el sitio (contribuir.html): palabras asignadas, URL de subida, confirmación, listado y borrado.
// Ni la app ni el sitio suben video: procesan la toma en el dispositivo y suben solo un CSV de puntos de MediaPipe
// (formato de la tesis). El servidor lo valida al confirmar y borra cualquier otra cosa.
'use strict';
const { app } = require('@azure/functions');
const crypto = require('node:crypto');
const { handler, created, readJson } = require('../shared/http');
const { appPrincipal, webPrincipal, webWritePrincipal, AuthError } = require('../shared/auth');
const { validateClipRequest, validateKeypointsCsv, clipPath, clipSource, nextAssignments, InputError, RULES } = require('../shared/logic');
const S = require('../shared/store');

/** Signante activo. `principal` es quién llama: la app (token) o el sitio (sesión). */
async function activeSigner(req, principal = appPrincipal) {
  const c = await S.contributorFor(await principal(req));
  if (!c || c.status === 'revoked') throw new AuthError('Regístrate como signante para contribuir.');
  if (c.status === 'pending') throw Object.assign(new InputError('Tu cuenta está en revisión. Te avisaremos al activarla.'), { status: 403 });
  if (c.ruta === 'apoyo') throw Object.assign(new InputError('Tu registro es solo de apoyo económico. Actualízalo para grabar señas.'), { status: 403 });
  if (c.consentVersion !== RULES.consentVersion) throw Object.assign(new InputError('Revisa y acepta la nueva versión del consentimiento.'), { status: 428 });
  return c;
}

const assignments = principal => handler(async req => {
    const c = await activeSigner(req, principal);
    const limit = Math.min(30, Math.max(1, Number(new URL(req.url).searchParams.get('limit')) || 10));
    const v = await S.vocabulary();
    return { assignments: nextAssignments({ stats: await S.allStats(v.accepted), mine: await S.myTakes(c.rowKey), limit, vocabulary: v.assignmentOrder }), minTakes: RULES.minTakesPerLabel };
  });
app.http('appAssignments', { route: 'app/assignments', methods: ['GET'], authLevel: 'anonymous', handler: assignments(appPrincipal) });
app.http('webAssignments', { route: 'web/assignments', methods: ['GET'], authLevel: 'anonymous', handler: assignments(webPrincipal) });

/** Tomas aceptadas que esta persona ya tiene de la palabra o propuesta. */
async function takesSoFar(c, body) {
  const rows = body.kind === 'suggestion'
    ? await S.list(S.T.clips, S.odata`PartitionKey eq ${c.rowKey} and suggestionId eq ${String(body.suggestionId || '')} and status eq 'accepted'`)
    : await S.list(S.T.clips, S.odata`PartitionKey eq ${c.rowKey} and label eq ${String(body.label || '')} and status eq 'accepted'`);
  return rows.length;
}
const knownLabels = async body => (body.kind === 'suggestion' ? undefined : (await S.vocabulary()).set);

/** Fila de la tabla Clips con los metadatos de la toma. */
const clipRow = (c, clip, uploadId, path, body, source) => ({
  partitionKey: c.rowKey, rowKey: uploadId, kind: clip.kind, label: clip.label || '', suggestionId: clip.suggestionId || '',
  take: clip.take, durationMs: clip.durationMs, fps: clip.fps, validFrameRatio: clip.validFrameRatio,
  imageWidth: clip.imageWidth, imageHeight: clip.imageHeight, camera: clip.camera, source,
  device: String(body.device || '').slice(0, 60), appVersion: String(body.appVersion || '').slice(0, 20),
  keypointsPath: path, createdAt: new Date().toISOString(),
});

/** Revisa el CSV de puntos de una toma; lanza InputError con el motivo si no sirve. */
function checkCsv(text, clip) {
  if (!text) throw new InputError('La toma no se subió completa. Grábala de nuevo.');
  const check = validateKeypointsCsv(text, { classification: clip.kind === 'suggestion' ? clip.suggestionId : clip.label });
  if (check.validRatio < RULES.minValidFrameRatio) throw new InputError('No se vio bien el cuerpo o las manos en la toma.');
  return check;
}

/** Cuenta la toma aceptada y devuelve el avance de quien la grabó. */
async function countTake(clip, who) {
  const progress = clip.kind === 'vocabulary' ? await S.addTake(clip.label, who, +1) : null;
  const mine = clip.kind === 'vocabulary' ? (await S.myTakes(who))[clip.label] || 0 : null;
  return { status: 'accepted', take: clip.take, myTakes: mine, labelComplete: mine >= RULES.minTakesPerLabel, progress };
}

app.http('appUploadStart', { route: 'app/uploads', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => {
    const c = await activeSigner(req);
    const body = await readJson(req) || {};
    const clip = validateClipRequest(body, { takesSoFar: await takesSoFar(c, body), knownLabels: await knownLabels(body) });
    const uploadId = crypto.randomUUID().slice(0, 8);
    const path = clipPath({ ...clip, signerCode: c.rowKey, uploadId });
    const row = clipRow(c, clip, uploadId, path.keypoints, body, '');
    await S.create(S.T.clips, { ...row, source: clipSource(row), status: 'issued' });
    return created({ uploadId, take: clip.take, keypointsUrl: S.uploadUrl(path.keypoints), expiresInSeconds: 900 });
  }) });

app.http('appUploadCommit', { route: 'app/uploads/{id}/commit', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => {
    const c = await activeSigner(req);
    const clip = await S.get(S.T.clips, c.rowKey, req.params.id);
    if (!clip || clip.status !== 'issued') throw Object.assign(new InputError('No encontramos esa toma.'), { status: 404 });
    const { size, text } = await S.readBlobText(clip.keypointsPath, RULES.maxKeypointsBytes);
    let check;
    try {
      check = checkCsv(text, clip);
    } catch (e) {
      await S.deleteBlob(clip.keypointsPath);
      await S.upsert(S.T.clips, { partitionKey: c.rowKey, rowKey: clip.rowKey, status: 'rejected', reason: text ? 'format' : 'upload' });
      throw e;
    }
    // Aceptada de forma provisional: cuenta para el avance; la revisión humana puede rechazarla después.
    await S.upsert(S.T.clips, { partitionKey: c.rowKey, rowKey: clip.rowKey, status: 'accepted', bytes: size,
      frames: check.frames, validFrames: check.validFrames, committedAt: new Date().toISOString() });
    return countTake(clip, c.rowKey);
  }) });

/**
 * Toma grabada en el sitio. El CSV (~250 KB) llega en la misma solicitud, se valida ANTES de guardarlo y queda igual que
 * las tomas de la app: misma ruta en Blob, misma fila en Clips (con source='web') y mismo conteo. Así el navegador
 * nunca habla directo con el almacenamiento (no hace falta abrir CORS en la cuenta).
 */
app.http('webTake', { route: 'web/takes', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => {
    const c = await activeSigner(req, webWritePrincipal);
    const body = await readJson(req) || {};
    if (body.camera !== 'back') throw new InputError('Las señas se graban solo desde el celular, con la cámara trasera.');
    if (body.kind === 'suggestion') {
      const s = await S.get(S.T.suggestions, 's', String(body.suggestionId || ''));
      if (!s || s.contributorId !== c.rowKey) throw new InputError('Propuesta desconocida.');
      if (s.status === 'accepted') throw new InputError('¡Tu propuesta ya fue aceptada! Búscala en el vocabulario y grábala ahí.');
    }
    const clip = validateClipRequest(body, { takesSoFar: await takesSoFar(c, body), knownLabels: await knownLabels(body) });
    const csv = typeof body.csv === 'string' ? body.csv : '';
    if (csv.length > RULES.maxKeypointsBytes) throw new InputError('El archivo de puntos es demasiado grande.');
    const check = checkCsv(csv, clip);
    const uploadId = crypto.randomUUID().slice(0, 8);
    const path = clipPath({ ...clip, signerCode: c.rowKey, uploadId }).keypoints;
    const row = clipRow(c, clip, uploadId, path, body, 'web');
    await S.create(S.T.clips, { ...row, status: 'issued' });
    const bytes = await S.writeBlobText(path, csv);
    await S.upsert(S.T.clips, { partitionKey: c.rowKey, rowKey: uploadId, status: 'accepted', bytes, frames: check.frames, validFrames: check.validFrames, committedAt: new Date().toISOString() });
    return created({ uploadId, ...(await countTake(clip, c.rowKey)) });
  }) });

const listClips = principal => handler(async req => {
    const c = await activeSigner(req, principal);
    const rows = await S.list(S.T.clips, S.odata`PartitionKey eq ${c.rowKey} and status eq 'accepted'`);
    return { clips: rows.map(r => ({ id: r.rowKey, kind: r.kind, label: r.label, suggestionId: r.suggestionId, take: r.take, createdAt: r.createdAt })) };
  });
app.http('appClips', { route: 'app/clips', methods: ['GET'], authLevel: 'anonymous', handler: listClips(appPrincipal) });
app.http('webClips', { route: 'web/clips', methods: ['GET'], authLevel: 'anonymous', handler: listClips(webPrincipal) });

const deleteClip = principal => handler(async req => {
    const c = await activeSigner(req, principal);
    const clip = await S.get(S.T.clips, c.rowKey, req.params.id);
    if (!clip || clip.status === 'deleted') return { deleted: true };
    if (clip.videoPath) await S.deleteBlob(clip.videoPath); // tomas antiguas (antes del 20-dic-2026)
    await S.deleteBlob(clip.keypointsPath);
    if (clip.status === 'accepted' && clip.kind === 'vocabulary') await S.addTake(clip.label, c.rowKey, -1);
    await S.upsert(S.T.clips, { partitionKey: c.rowKey, rowKey: clip.rowKey, status: 'deleted' });
    return { deleted: true };
  });
app.http('appClipDelete', { route: 'app/clips/{id}', methods: ['DELETE'], authLevel: 'anonymous', handler: deleteClip(appPrincipal) });
app.http('webClipDelete', { route: 'web/clips/{id}', methods: ['DELETE'], authLevel: 'anonymous', handler: deleteClip(webWritePrincipal) });
