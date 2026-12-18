// Grabación desde la app: palabras asignadas, URL de subida, confirmación, listado y borrado.
'use strict';
const { app } = require('@azure/functions');
const crypto = require('node:crypto');
const { handler, created, readJson } = require('../shared/http');
const { appPrincipal, AuthError } = require('../shared/auth');
const { validateClipRequest, clipPath, nextAssignments, InputError, RULES } = require('../shared/logic');
const S = require('../shared/store');

async function activeSigner(req) {
  const c = await S.contributorFor(await appPrincipal(req));
  if (!c || c.status === 'revoked') throw new AuthError('Regístrate como signante para contribuir.');
  if (c.status === 'pending') throw Object.assign(new InputError('Tu cuenta está en revisión. Te avisaremos al activarla.'), { status: 403 });
  if (c.ruta === 'apoyo') throw Object.assign(new InputError('Tu registro es solo de apoyo económico. Actualízalo para grabar señas.'), { status: 403 });
  if (c.consentVersion !== RULES.consentVersion) throw Object.assign(new InputError('Revisa y acepta la nueva versión del consentimiento.'), { status: 428 });
  return c;
}

app.http('appAssignments', { route: 'app/assignments', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async req => {
    const c = await activeSigner(req);
    const limit = Math.min(30, Math.max(1, Number(new URL(req.url).searchParams.get('limit')) || 10));
    return { assignments: nextAssignments({ stats: await S.allStats(), mine: await S.myTakes(c.rowKey), limit }), minTakes: RULES.minTakesPerLabel };
  }) });

app.http('appUploadStart', { route: 'app/uploads', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => {
    const c = await activeSigner(req);
    const body = await readJson(req) || {};
    const accepted = body.kind === 'suggestion'
      ? await S.list(S.T.clips, S.odata`PartitionKey eq ${c.rowKey} and suggestionId eq ${String(body.suggestionId || '')} and status eq 'accepted'`)
      : await S.list(S.T.clips, S.odata`PartitionKey eq ${c.rowKey} and label eq ${String(body.label || '')} and status eq 'accepted'`);
    const clip = validateClipRequest(body, { takesSoFar: accepted.length });
    const uploadId = crypto.randomUUID().slice(0, 8);
    const path = clipPath({ ...clip, signerCode: c.rowKey, uploadId });
    await S.create(S.T.clips, {
      partitionKey: c.rowKey, rowKey: uploadId, kind: clip.kind, label: clip.label || '', suggestionId: clip.suggestionId || '',
      take: clip.take, durationMs: clip.durationMs, fps: clip.fps, validFrameRatio: clip.validFrameRatio,
      device: String(body.device || '').slice(0, 60), appVersion: String(body.appVersion || '').slice(0, 20),
      videoPath: path.video, keypointsPath: path.keypoints, status: 'issued', createdAt: new Date().toISOString(),
    });
    return created({ uploadId, take: clip.take, videoUrl: S.uploadUrl(path.video), keypointsUrl: S.uploadUrl(path.keypoints), expiresInSeconds: 900 });
  }) });

app.http('appUploadCommit', { route: 'app/uploads/{id}/commit', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => {
    const c = await activeSigner(req);
    const clip = await S.get(S.T.clips, c.rowKey, req.params.id);
    if (!clip || clip.status !== 'issued') throw Object.assign(new InputError('No encontramos esa toma.'), { status: 404 });
    const size = await S.blobSize(clip.videoPath);
    const max = Number(process.env.LISA_MAX_CLIP_BYTES || 25 * 1024 * 1024);
    if (!size || size > max || !(await S.blobSize(clip.keypointsPath))) {
      await S.deleteBlob(clip.videoPath); await S.deleteBlob(clip.keypointsPath);
      await S.upsert(S.T.clips, { partitionKey: c.rowKey, rowKey: clip.rowKey, status: 'rejected', reason: 'upload' });
      throw new InputError('La toma no se subió completa. Grábala de nuevo.');
    }
    // Aceptada de forma provisional: cuenta para el avance; la revisión humana puede rechazarla después.
    await S.upsert(S.T.clips, { partitionKey: c.rowKey, rowKey: clip.rowKey, status: 'accepted', bytes: size, committedAt: new Date().toISOString() });
    const progress = clip.kind === 'vocabulary' ? await S.addTake(clip.label, c.rowKey, +1) : null;
    const mine = clip.kind === 'vocabulary' ? (await S.myTakes(c.rowKey))[clip.label] || 0 : null;
    return { status: 'accepted', take: clip.take, myTakes: mine, labelComplete: mine >= RULES.minTakesPerLabel, progress };
  }) });

app.http('appClips', { route: 'app/clips', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async req => {
    const c = await activeSigner(req);
    const rows = await S.list(S.T.clips, S.odata`PartitionKey eq ${c.rowKey} and status eq 'accepted'`);
    return { clips: rows.map(r => ({ id: r.rowKey, kind: r.kind, label: r.label, suggestionId: r.suggestionId, take: r.take, createdAt: r.createdAt })) };
  }) });

app.http('appClipDelete', { route: 'app/clips/{id}', methods: ['DELETE'], authLevel: 'anonymous',
  handler: handler(async req => {
    const c = await activeSigner(req);
    const clip = await S.get(S.T.clips, c.rowKey, req.params.id);
    if (!clip || clip.status === 'deleted') return { deleted: true };
    await S.deleteBlob(clip.videoPath); await S.deleteBlob(clip.keypointsPath);
    if (clip.status === 'accepted' && clip.kind === 'vocabulary') await S.addTake(clip.label, c.rowKey, -1);
    await S.upsert(S.T.clips, { partitionKey: c.rowKey, rowKey: clip.rowKey, status: 'deleted' });
    return { deleted: true };
  }) });
