'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const L = require('../src/shared/logic');

const okBody = (ruta = 'signante', over = {}) => ({
  ruta,
  perfil: { nombre: 'Ana', estado: 'Jalisco', edad: '25 a 34', relacion: 'sorda', mayorDeEdad: true, ...over },
  consents: ['privacy', 'image_training', 'contribution_terms'].map(id => ({ id, version: L.RULES.consentVersion, granted: true })),
});

test('registro de signante válido', () => {
  const r = L.validateRegistration(okBody());
  assert.equal(r.isSigner, true);
  assert.equal(r.perfil.estado, 'Jalisco');
});

test('signante sin consentimiento de imagen se rechaza', () => {
  const b = okBody(); b.consents = b.consents.filter(c => c.id !== 'image_training');
  assert.throws(() => L.validateRegistration(b), /consentimientos obligatorios/);
});

test('persona que apoya solo necesita aviso de privacidad', () => {
  const b = okBody('apoyo', { relacion: '' }); b.consents = [{ id: 'privacy', version: L.RULES.consentVersion, granted: true }];
  assert.equal(L.validateRegistration(b).isSigner, false);
});

test('menores de edad y versión vieja del aviso se rechazan', () => {
  assert.throws(() => L.validateRegistration(okBody('signante', { mayorDeEdad: false })), /18 años/);
  const b = okBody(); b.consents[0].version = '2020-01-01';
  assert.throws(() => L.validateRegistration(b), /versión/);
});

test('clip: palabra, duración, fps y encuadre', () => {
  const base = { label: 'hospital', durationMs: 2000, fps: 30, validFrameRatio: 0.95 };
  assert.equal(L.validateClipRequest(base).take, 1);
  assert.equal(L.validateClipRequest(base, { takesSoFar: 2 }).take, 3);
  assert.throws(() => L.validateClipRequest({ ...base, label: 'xyz' }), /desconocida/);
  assert.throws(() => L.validateClipRequest({ ...base, durationMs: 300 }), /durar/);
  assert.throws(() => L.validateClipRequest({ ...base, fps: 10 }), /15/);
  const meta = L.validateClipRequest({ ...base, imageWidth: 1280, imageHeight: 720, camera: 'front' });
  assert.deepEqual([meta.imageWidth, meta.imageHeight, meta.camera], [1280, 720, 'front']);
  assert.throws(() => L.validateClipRequest({ ...base, validFrameRatio: 0.5 }), /manos/);
  assert.throws(() => L.validateClipRequest(base, { takesSoFar: L.RULES.maxTakesPerLabel }), /suficientes/);
});

test('ruta del clip en la carpeta de su palabra', () => {
  const p = L.clipPath({ kind: 'vocabulary', label: 'hospital', signerCode: 'S-7K3Q9', take: 2, uploadId: 'ab12cd34' });
  assert.equal(p.keypoints, 'vocabulario/hospital/S-7K3Q9/hospital__S-7K3Q9__t02__ab12cd34.csv');
  assert.equal(p.video, undefined, 'nunca hay ruta de video');
  const s = L.clipPath({ kind: 'suggestion', suggestionId: 'tamal-1a2b3c', signerCode: 'S-7K3Q9', take: 1, uploadId: 'x' });
  assert.match(s.keypoints, /^sugerencias\/tamal-1a2b3c\/S-7K3Q9\//);
});

const row = (frame, label = 'hospital', hands = true) =>
  [1, label, frame, frame * 33.3, ...Array(126).fill(hands ? 0.5 : 0), ...Array(100).fill(0.4)].join(',');

test('CSV de puntos: formato de la tesis, 230 columnas, sin video', () => {
  const csv = [0, 1, 2, 3, 4, 5].map(f => row(f, 'hospital', f !== 5)).join('\n') + '\n';
  const r = L.validateKeypointsCsv(csv, { classification: 'hospital' });
  assert.deepEqual([r.frames, r.validFrames], [6, 5]);
  assert.throws(() => L.validateKeypointsCsv(csv, { classification: 'pie' }), /palabra/);
  assert.throws(() => L.validateKeypointsCsv([0, 1, 2, 3, 4].map(f => row(f) + ',1').join('\n')), /230/);
  assert.throws(() => L.validateKeypointsCsv([0, 1, 1, 2, 3].map(f => row(f)).join('\n')), /orden/);
  assert.throws(() => L.validateKeypointsCsv('\u0000\u0000\u0000ftypisom' + 'x'.repeat(500)), /cuadros|230/);
  assert.throws(() => L.validateKeypointsCsv([0, 1, 2, 3, 4].map(f => row(f).replace(',0.4', ',NaN')).join('\n')), /inválidos/);
});

test('conteo: un signante cuenta solo con 3 tomas, sumado a lo que ya tenemos', () => {
  const p = L.labelProgress({ baselineSigners: 1, takesBySigner: { a: 3, b: 2, c: 5 } });
  assert.deepEqual([p.signers, p.communitySigners, p.totalTakes, p.pct], [3, 2, 10, 30]);
});

test('asignaciones: primero lo que empezaste, luego lo que menos signantes tiene', () => {
  const stats = Object.fromEntries(L.labels.map(l => [l, { signers: 5 }]));
  stats.pie.signers = 1; stats.tos.signers = 2;
  const a = L.nextAssignments({ stats, mine: { hospital: 1, ayer: 3 }, limit: 3 });
  assert.deepEqual(a.map(x => x.label), ['hospital', 'pie', 'tos']);
  assert.equal(a[0].takesNeeded, 2);
  assert.ok(!a.some(x => x.label === 'ayer'));
});

test('código de contribuyente y slug', () => {
  assert.match(L.newSignerCode(), /^S-[0-9A-HJKMNP-TV-Z]{5}$/);
  assert.equal(L.slugify('Mañana Pública'), 'manana_publica');
});

test('calificación de Reconocer: solo ids de palabra, modelo y acierto', () => {
  const ok = L.validateFeedback({ modelId: 'v2norm_ep20', platform: 'ios', appVersion: '0.4.0', items: [{ label: 'hospital', correct: true }, { label: 'si', correct: false }], foto: 'x' });
  assert.deepEqual(Object.keys(ok).sort(), ['appVersion', 'items', 'modelId', 'platform']);
  assert.equal(ok.items.length, 2);
  assert.throws(() => L.validateFeedback({ ...ok, items: [{ label: 'xyz', correct: true }] }), /desconocida/);
  assert.throws(() => L.validateFeedback({ ...ok, items: [{ label: 'si', correct: 'si' }] }), /acertada/);
  assert.throws(() => L.validateFeedback({ ...ok, items: [] }), /entre 1 y 30/);
  assert.throws(() => L.validateFeedback({ ...ok, modelId: '../x' }), /modelo/);
  assert.throws(() => L.validateFeedback({ ...ok, platform: 'web' }), /Plataforma/);
});

test('resumen de calificaciones: un voto por visitante, palabra y día', () => {
  const r = (label, correct, v, day = '2026-12-20') => ({ partitionKey: 'm1', label, correct, v, day });
  const s = L.feedbackSummary([r('si', true, 'a'), r('si', true, 'a'), r('si', false, 'b'), r('no', true, 'a'), r('si', true, 'a', '2026-12-21')]);
  assert.deepEqual(s.m1.si, { ok: 2, total: 3, rate: 0.667 });
  assert.deepEqual(s.m1.no, { ok: 1, total: 1, rate: 1 });
});
