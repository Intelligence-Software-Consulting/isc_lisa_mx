// Panel de administración: métricas agregadas. Solo cuentas Microsoft de ISC listadas en LISA_ADMIN_EMAILS.
// El tenant lo fija openIdIssuer en staticwebapp.config.json (solo cuentas de ISC pueden iniciar sesión con Microsoft).
'use strict';
const { app } = require('@azure/functions');
const { handler } = require('../shared/http');
const { isAdmin, summarize } = require('../shared/metrics');
const S = require('../shared/store');

class Forbidden extends Error { constructor(who) { super(`Esta cuenta (${who || 'sin sesión'}) no está en la lista de administradores de ISC.`); this.status = 403; } }
function requireAdmin(req) {
  // staticwebapp.config.json exige sesión en /api/admin/*; aquí se decide quién es administrador.
  const raw = req.headers.get('x-ms-client-principal');
  const p = raw ? JSON.parse(Buffer.from(raw, 'base64').toString('utf8')) : null;
  if (!isAdmin(p, { adminEmails: process.env.LISA_ADMIN_EMAILS })) throw new Forbidden(p?.userDetails);
  return p;
}

app.http('adminSummary', { route: 'admin/summary', methods: ['GET'], authLevel: 'anonymous',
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
    return { ...summarize({ days, events, contributors, clips, donations, labelStats, storageBytes, paymentsLive: process.env.LISA_PAYMENTS_LIVE === 'true' }), viewer: p.userDetails };
  }) });
