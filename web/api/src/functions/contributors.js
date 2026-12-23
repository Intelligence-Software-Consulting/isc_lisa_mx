// Registro de contribuyentes (web y app), consulta y revocación.
'use strict';
const { app } = require('@azure/functions');
const { handler, created, readJson } = require('../shared/http');
const { webPrincipal, appPrincipal } = require('../shared/auth');
const { validateRegistration, newSignerCode, RULES, InputError } = require('../shared/logic');
const S = require('../shared/store');

async function register(principal, body, channel) {
  const reg = validateRegistration(body);
  let c = await S.contributorFor(principal);
  const now = new Date().toISOString();
  if (!c) {
    let code;
    for (let i = 0; i < 6 && !code; i++) {
      const candidate = newSignerCode();
      try { await S.create(S.T.contributors, { partitionKey: 'c', rowKey: candidate, createdAt: now }); code = candidate; } catch (e) { if (e.statusCode !== 409) throw e; }
    }
    if (!code) throw new Error('No se pudo generar un código único.');
    await S.create(S.T.identities, { partitionKey: principal.provider, rowKey: principal.subject, contributorId: code });
    c = { rowKey: code, createdAt: now };
  }
  const auto = process.env.LISA_AUTO_APPROVE_CONTRIBUTORS !== 'false';
  await S.upsert(S.T.contributors, {
    partitionKey: 'c', rowKey: c.rowKey, ruta: reg.ruta, email: principal.email,
    perfil: JSON.stringify(reg.perfil), consentVersion: RULES.consentVersion, updatedAt: now,
    status: reg.isSigner ? (c.status === 'active' || auto ? 'active' : 'pending') : 'supporter',
    promoAllowed: !!reg.consents.image_promotion?.granted,
  });
  await S.recordConsents(c.rowKey, reg.consents, channel);
  return created({ contributorCode: c.rowKey, ruta: reg.ruta, status: reg.isSigner ? (auto ? 'active' : 'pending') : 'supporter' });
}

function view(c) {
  if (!c || c.status === 'revoked') return null;
  return { contributorCode: c.rowKey, ruta: c.ruta, status: c.status, consentVersion: c.consentVersion, needsConsent: c.consentVersion !== RULES.consentVersion, promoAllowed: !!c.promoAllowed };
}

async function revoke(principal) {
  const c = await S.contributorFor(principal);
  if (!c) throw Object.assign(new InputError('No encontramos tu registro.'), { status: 404 });
  const now = new Date().toISOString();
  await S.upsert(S.T.contributors, { partitionKey: 'c', rowKey: c.rowKey, status: 'revoked', revokedAt: now, perfil: '{}', email: '' });
  await S.create(S.T.consents, { partitionKey: c.rowKey, rowKey: `${now}_revocation`, consentId: 'revocation', granted: false, version: RULES.consentVersion });
  // Borrado inmediato de clips y de su conteo. Si hay muchos, un proceso nocturno termina lo pendiente (plazo máximo: 30 días).
  for (const clip of await S.list(S.T.clips, S.odata`PartitionKey eq ${c.rowKey}`)) {
    if (clip.videoPath) await S.deleteBlob(clip.videoPath);
    if (clip.keypointsPath) await S.deleteBlob(clip.keypointsPath);
    if (clip.status === 'accepted' && clip.kind === 'vocabulary') await S.addTake(clip.label, c.rowKey, -1);
    await S.upsert(S.T.clips, { partitionKey: c.rowKey, rowKey: clip.rowKey, status: 'deleted' });
  }
  return { revoked: true };
}

// Web (sesión de Static Web Apps)
app.http('contributorsCreate', { route: 'contributors', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => register(webPrincipal(req), await readJson(req), 'web')) });
app.http('contributorsMe', { route: 'contributors/me', methods: ['GET', 'DELETE'], authLevel: 'anonymous',
  handler: handler(async req => {
    const p = webPrincipal(req);
    if (req.method === 'DELETE') return revoke(p);
    const c = await S.contributorFor(p);
    const v = view(c);
    // El sitio usa el perfil para no volver a pedirlo cuando cambia el consentimiento o alguien se suma como signante.
    return v ? { ...v, perfil: JSON.parse(c.perfil || '{}') } : {};
  }) });

// Sesión para grabar desde el sitio (contribuir.html): lo mismo que recibe la app.
app.http('webSession', { route: 'web/session', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async req => ({ contributor: view(await S.contributorFor(webPrincipal(req))), rules: RULES })) });

// App (ID token de Google o Apple)
app.http('appSession', { route: 'app/session', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async req => ({ contributor: view(await S.contributorFor(await appPrincipal(req))), rules: RULES })) });
app.http('appRegister', { route: 'app/register', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => register(await appPrincipal(req), await readJson(req), 'app')) });
app.http('appRevoke', { route: 'app/me', methods: ['DELETE'], authLevel: 'anonymous',
  handler: handler(async req => revoke(await appPrincipal(req))) });

module.exports = { register, view, revoke };
