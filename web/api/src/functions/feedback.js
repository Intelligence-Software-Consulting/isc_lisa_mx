// Calificación anónima de Reconocer (✓/✗ por palabra al terminar una frase). Sin cuenta, sin imagen, sin puntos.
'use strict';
const { app } = require('@azure/functions');
const crypto = require('node:crypto');
const { handler, readJson } = require('../shared/http');
const { validateFeedback } = require('../shared/logic');
const { visitorHash, day } = require('../shared/metrics');
const S = require('../shared/store');

const salt = () => process.env.LISA_ANALYTICS_SALT || crypto.createHash('sha256').update(String(process.env.LISA_STORAGE_CONNECTION || '')).digest('hex');
const clientIp = req => String(req.headers.get('x-forwarded-for') || req.headers.get('x-client-ip') || '').split(',')[0].trim().replace(/:\d+$/, '');

app.http('recognitionFeedback', { route: 'feedback', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => {
    const f = validateFeedback(await readJson(req));
    const d = day();
    const v = visitorHash({ ip: clientIp(req), userAgent: String(req.headers.get('user-agent') || '').slice(0, 300), date: d, salt: salt() });
    const base = `${Date.now()}_${crypto.randomUUID().slice(0, 6)}`;
    for (const [i, it] of f.items.entries()) {
      await S.create(S.T.feedback, { partitionKey: f.modelId, rowKey: `${base}_${i}`, label: it.label, correct: it.correct,
        platform: f.platform, appVersion: f.appVersion, day: d, v });
    }
    return { saved: f.items.length };
  }) });
