// Panel de administración: roles (Entra ID de ISC) y métricas agregadas. Solo rol "admin".
'use strict';
const { app } = require('@azure/functions');
const { handler, readJson } = require('../shared/http');
const { rolesFor, summarize } = require('../shared/metrics');
const S = require('../shared/store');

// Static Web Apps llama a esta función en cada inicio de sesión (auth.rolesSource) con los claims del usuario.
// Si falla, nadie podría entrar (tampoco con Google), por eso siempre responde.
app.http('roles', { route: 'roles', methods: ['POST'], authLevel: 'anonymous',
  handler: async (req, context) => {
    try {
      const roles = rolesFor(await readJson(req), { adminEmails: process.env.LISA_ADMIN_EMAILS, tenantId: process.env.LISA_ADMIN_TENANT_ID });
      return { jsonBody: { roles } };
    } catch (e) { context.error(e); return { jsonBody: { roles: [] } }; }
  } });

class Forbidden extends Error { constructor() { super('Solo el equipo de ISC puede ver este panel.'); this.status = 403; } }
function requireAdmin(req) {
  // staticwebapp.config.json ya bloquea /api/admin/* sin el rol; esto es una segunda barrera.
  const raw = req.headers.get('x-ms-client-principal');
  const p = raw ? JSON.parse(Buffer.from(raw, 'base64').toString('utf8')) : null;
  if (!p?.userRoles?.includes('admin') || p.identityProvider !== 'aad') throw new Forbidden();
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
