'use strict';
// Grabar desde el sitio: lógica del navegador (site/js/contribuir-core.js), API /api/web/* y revisión en el panel.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const L = require('../src/shared/logic');
const { loadApi, signer, csvFor, recordTake } = require('../test-support/fake-api');

const WEB = path.join(__dirname, '..', '..');
const read = p => JSON.parse(fs.readFileSync(path.join(WEB, p), 'utf8'));
const core = import(pathToFileURL(path.join(WEB, 'site/js/contribuir-core.js')));
const guidance = read('site/data/framing_guidance.v1.json');

const near = (n, f) => Array.from({ length: n }, (_, i) => f(i));
/** Resultado de MediaPipe con el encuadre de referencia; `hands` = 'up' | 'down' | 'none'. */
function result({ hands = 'up', dx = 0 } = {}) {
  const pose = near(33, () => ({ x: 0.5, y: 0.6, z: 0, visibility: 0.99 }));
  Object.assign(pose[0], { x: 0.506 + dx, y: 0.291 }); Object.assign(pose[11], { x: 0.602 + dx, y: 0.472 }); Object.assign(pose[12], { x: 0.42 + dx, y: 0.472 });
  const y = hands === 'up' ? 0.5 : 0.9;
  return { poseLandmarks: [pose], leftHandLandmarks: [], rightHandLandmarks: hands === 'none' ? [] : [near(21, i => ({ x: 0.4 + i / 1000, y, z: -0.01 }))] };
}

test('el sitio usa los mismos contratos que las apps', async () => {
  const { LANDSCAPE } = await core;
  assert.deepEqual(guidance, read('../contracts/framing_guidance.v1.json'));
  const r = read('../contracts/model_contract.v1.json').camera.framing_reference;
  assert.equal(LANDSCAPE.nose_x, r.nose.x[1]); assert.equal(LANDSCAPE.nose_y, r.nose.y[1]);
  assert.equal(LANDSCAPE.right_shoulder_x, r.right_shoulder_12.x[1]); assert.equal(LANDSCAPE.left_shoulder_x, r.left_shoulder_11.x[1]);
  const c = read('../contracts/contribution_contract.v1.json');
  assert.equal(c.consent_version, L.RULES.consentVersion);
  assert.match(fs.readFileSync(path.join(WEB, 'site/js/registro.js'), 'utf8'), new RegExp(`CONSENT_VERSION = '${L.RULES.consentVersion}'`));
  for (const f of ['privacidad', 'consentimiento', 'terminos']) assert.match(fs.readFileSync(path.join(WEB, `site/legal/${f}.html`), 'utf8'), new RegExp('Versión ' + L.RULES.consentVersion));
});

test('la página de grabar solo puede conectarse a nuestro dominio y usar la cámara', () => {
  const cfg = read('site/staticwebapp.config.json');
  const h = cfg.routes.find(r => r.route === '/contribuir*').headers;
  assert.match(h['content-security-policy'], /connect-src 'self';/);
  assert.match(h['permissions-policy'], /camera=\(self\)/);
  assert.match(cfg.globalHeaders['permissions-policy'], /camera=\(\)/);
  assert.deepEqual(cfg.routes.find(r => r.route === '/api/web/*').allowedRoles, ['authenticated']);
});

test('encuadre: verde tras sostenerse, y aviso cuando la persona se mueve', async () => {
  const { Framing, toFrame } = await core;
  const f = new Framing(guidance), opts = { landscape: true, luma: 0.5 };
  const run = (from, to, r, o = opts) => { let s; for (let t = from; t < to; t += 1 / 30) s = f.update(toFrame(result(r), t), o); return s; };
  assert.equal(run(0, 0.5), 'stabilizing');
  assert.equal(run(0.5, 1), 'ready');
  assert.equal(run(1, 1.2, { hands: 'none' }), 'ready'); // histéresis
  assert.equal(run(1.2, 2, { hands: 'none' }), 'searching'); assert.equal(f.issue, 'show_hands');
  f.reset(); run(0, 1);
  assert.equal(run(1, 3, { hands: 'none' }, { ...opts, ignoreHands: true }), 'ready');
  assert.equal(run(3, 5, { dx: -0.2 }), 'searching'); assert.equal(f.issue, 'move_left');
});

test('toma: empieza con las manos, se corta al bajarlas y no guarda cuadros sin manos en los extremos', async () => {
  const { Take, toFrame, measure, problem } = await core;
  const k = new Take(L.RULES, 9 / 16); let t = 0, stop = false;
  const feed = (n, hands) => { for (let i = 0; i < n && !stop; i++, t += 1 / 30) stop = k.push(toFrame(result({ hands }), t)); };
  feed(15, 'none'); assert.equal(k.frames.length, 0);
  feed(40, 'up'); assert.equal(stop, false);
  feed(40, 'none'); assert.equal(stop, true);
  const fr = k.finish(), m = measure(fr);
  assert.equal(fr.length, 40); assert.equal(m.validFrameRatio, 1); assert.ok(Math.abs(m.fps - 30) < 0.1);
  assert.equal(problem(m, L.RULES), null);
  assert.equal(problem({ ...m, fps: 10 }, L.RULES), 'fps'); assert.equal(problem({ ...m, durationMs: 500 }, L.RULES), 'short');
  assert.equal(problem({ ...m, validFrameRatio: 0.5, poseRatio: 1 }, L.RULES), 'hands'); assert.equal(problem(measure([]), L.RULES), 'hands');
  const long = new Take(L.RULES, 9 / 16); let n = 0;
  while (!long.push(toFrame(result(), n / 30))) n++;
  assert.ok(long.elapsed <= 4 && long.elapsed > 3.6);
});

test('el CSV del navegador es el de la tesis: 230 columnas, RH | LH | POSE, y lo acepta el servidor', async () => {
  const { toFrame, toCsv, fromCsv, num } = await core;
  assert.deepEqual([0, 1, 0.5, 0.1234567, -0.0000001, -1.25, 100].map(num), ['0.0', '1.0', '0.5', '0.123457', '0.0', '-1.25', '100.0']);
  const frames = near(30, i => toFrame(result(), 10 + i / 30));
  const csv = toCsv(frames, 2, 'hospital'), c = csv.split('\n')[1].split(',');
  assert.equal(c.length, 230); assert.deepEqual(c.slice(0, 4), ['2', 'hospital', '1', '33.3']);
  assert.equal(c[4], '0.4');          // mano derecha primero
  assert.equal(c[4 + 63], '0.0');     // mano izquierda ausente
  assert.equal(c[4 + 126], '0.506');  // nariz
  assert.equal(L.validateKeypointsCsv(csv, { classification: 'hospital' }).validRatio, 1);
  const back = fromCsv(csv);
  assert.ok(back[3].v.every((v, i) => Math.abs(v - frames[3].v[i]) < 1e-6)); assert.equal(back[3].valid, true);
});

const meta = { durationMs: 1500, fps: 25, validFrameRatio: 1, imageWidth: 1280, imageHeight: 720, camera: 'back', device: 'Web Chrome 143 Android GPU' };

test('flujo web: 3 tomas exactas, mismas carpetas y conteo que la app, y visibles en el panel', async () => {
  const api = loadApi();
  await signer(api.az, 'S-AAAAA', 'ana@x.mx'); await signer(api.az, 'S-BBBBB', 'beto@x.mx');
  const take = (web, b) => api.call('webTake', { web, body: { ...meta, kind: 'vocabulary', label: 'hospital', csv: csvFor(b?.label || 'hospital'), ...b } });

  assert.equal((await api.call('webSession', { web: 'ana@x.mx' })).contributor.contributorCode, 'S-AAAAA');
  assert.equal((await api.call('webSession', { web: 'nadie@x.mx' })).contributor, null);
  await assert.rejects(api.call('webTake', { body: { ...meta } }), e => e.status === 403);
  await assert.rejects(take('nadie@x.mx'), e => e.status === 401);
  await assert.rejects(take('ana@x.mx', { camera: 'webcam' }), /solo desde el celular/);
  await assert.rejects(take('ana@x.mx', { csv: 'esto es un video' }), /número de cuadros|formato/);
  await assert.rejects(take('ana@x.mx', { csv: csvFor('doctor') }), /no corresponde/);
  assert.equal(Object.keys(api.az.blobs).length, 0); // nada inválido llega al almacenamiento

  let r; for (let i = 0; i < 3; i++) r = await take('ana@x.mx');
  assert.equal(r.myTakes, 3); assert.equal(r.labelComplete, true); assert.equal(r.progress.communitySigners, 1);
  await assert.rejects(take('ana@x.mx'), /suficientes tomas/);
  assert.equal(Object.keys(api.az.blobs).filter(k => /^vocabulario\/hospital\/S-AAAAA\/hospital__S-AAAAA__t0[123]__\w{8}\.csv$/.test(k)).length, 3);
  // La app ve las tomas de la web (misma cuenta) y al revés.
  assert.equal((await api.call('appClips', { who: 'ana@x.mx' })).clips.length, 3);
  await recordTake(api, 'beto@x.mx', { label: 'hospital', kind: 'vocabulary', device: 'iPhone16,1 iOS 27.2' });
  assert.equal((await api.call('webClips', { web: 'beto@x.mx' })).clips.length, 1);

  // Propuesta desde la web, con sus tomas; nadie más puede grabar en ella.
  const p = await api.call('webSuggest', { web: 'ana@x.mx', body: { word: 'Tamal', meaning: 'comida' } });
  await take('ana@x.mx', { kind: 'suggestion', suggestionId: p.suggestionId, csv: csvFor(p.suggestionId) });
  await assert.rejects(take('beto@x.mx', { kind: 'suggestion', suggestionId: p.suggestionId, csv: csvFor(p.suggestionId) }), /desconocida/);
  assert.deepEqual((await api.call('adminProposals', { admin: true })).rows.map(x => [x.word, x.takes]), [['Tamal', 1]]);

  // Panel
  await assert.rejects(api.call('adminContributions', { web: 'ana@x.mx' }), /administradores/);
  const list = await api.call('adminContributions', { admin: true });
  assert.equal(list.rows.length, 5);
  assert.deepEqual(list.rows.reduce((m, x) => ({ ...m, [x.source]: (m[x.source] || 0) + 1 }), {}), { web: 4, ios: 1 });
  assert.ok(!JSON.stringify(list).includes('@'));
  const one = list.rows.find(x => x.label === 'hospital' && x.source === 'web'), params = { signer: one.signer, id: one.id };
  assert.equal((await api.call('adminTakePoints', { admin: true, params })).csv, csvFor('hospital'));
  await assert.rejects(api.call('adminTakePoints', { web: 'ana@x.mx', params }), /administradores/);

  // Rechazar descuenta y libera el lugar; restaurar respeta el máximo de 3.
  const signers = async () => (await api.call('vocabularyCatalog')).words.find(w => w.id === 'hospital').signers;
  const before = await signers();
  await api.call('adminTakeReview', { admin: true, params, body: { action: 'reject' } });
  await api.call('adminTakeReview', { admin: true, params, body: { action: 'reject' } }); // repetir no descuenta dos veces
  assert.equal(await signers(), before - 1);
  await take('ana@x.mx'); assert.equal(await signers(), before);
  await assert.rejects(api.call('adminTakeReview', { admin: true, params, body: { action: 'restore' } }), /ya tiene 3/);

  // Borrar y retirar la participación desde la web.
  const mine = (await api.call('webClips', { web: 'ana@x.mx' })).clips;
  await api.call('webClipDelete', { web: 'ana@x.mx', method: 'DELETE', params: { id: mine[0].id } });
  assert.equal(await signers(), before - 1);
  await api.call('contributorsMe', { web: 'ana@x.mx', method: 'DELETE' });
  assert.equal(Object.keys(api.az.blobs).filter(k => k.includes('S-AAAAA')).length, 0);
});

test('con un consentimiento anterior hay que aceptar el nuevo antes de grabar', async () => {
  const api = loadApi(); await signer(api.az, 'S-AAAAA', 'ana@x.mx');
  api.az.tables.Contributors.get('c|S-AAAAA').consentVersion = '2026-12-20';
  assert.equal((await api.call('webSession', { web: 'ana@x.mx' })).contributor.needsConsent, true);
  await assert.rejects(api.call('webTake', { web: 'ana@x.mx', body: { ...meta, label: 'hospital', csv: csvFor('hospital') } }), e => e.status === 428);
});

test('origen de las tomas anteriores, deducido del modelo de teléfono', () => {
  assert.deepEqual([{ device: 'iPhone16,1 iOS 27.2' }, { device: 'Google Pixel 9 Android 16' }, { source: 'web', device: 'Web Safari 27 iPhone GPU' }, {}].map(L.clipSource), ['ios', 'android', 'web', '']);
});
