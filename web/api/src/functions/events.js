// Medición propia y anónima del sitio: visitas y clics clave. Sin cookies y sin guardar la IP.
'use strict';
const { app } = require('@azure/functions');
const crypto = require('node:crypto');
const { sanitizeEvent, visitorHash, day } = require('../shared/metrics');
const S = require('../shared/store');

// Sal del identificador diario. Si no se define LISA_ANALYTICS_SALT, se deriva de la cadena de almacenamiento (secreta).
const salt = () => process.env.LISA_ANALYTICS_SALT || crypto.createHash('sha256').update(String(process.env.LISA_STORAGE_CONNECTION || '')).digest('hex');
const clientIp = req => String(req.headers.get('x-forwarded-for') || req.headers.get('x-client-ip') || '').split(',')[0].trim().replace(/:\d+$/, '');

app.http('events', { route: 'events', methods: ['POST'], authLevel: 'anonymous',
  handler: async (req, context) => {
    try {
      const text = (await req.text()).slice(0, 2048); // sendBeacon manda text/plain
      let body = null; try { body = JSON.parse(text); } catch {}
      const userAgent = String(req.headers.get('user-agent') || '').slice(0, 300);
      const e = sanitizeEvent(body, { userAgent });
      if (e) {
        const d = day();
        await S.create(S.T.events, {
          partitionKey: d, rowKey: `${Date.now()}_${crypto.randomUUID().slice(0, 8)}`,
          name: e.name, v: visitorHash({ ip: clientIp(req), userAgent, date: d, salt: salt() }), device: e.device, ...e.props,
        });
      }
    } catch (err) { context.warn('evento descartado', err?.message); }
    return { status: 204 }; // nunca rompe la página
  } });
