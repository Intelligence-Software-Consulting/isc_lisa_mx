// Apoyos económicos desde la página web (Stripe Checkout). La tarjeta se captura en la página de Stripe: aquí nunca pasa.
'use strict';
const { app } = require('@azure/functions');
const { handler, readJson } = require('../shared/http');
const P = require('../shared/payments');
const S = require('../shared/store');

const siteUrl = () => (process.env.LISA_SITE_URL || 'https://lisa.iscit.com.mx').replace(/\/$/, '');

// Freno sencillo contra abuso: 10 intentos por IP cada 10 minutos (por instancia).
const tries = new Map();
function throttle(req) {
  const ip = String(req.headers.get('x-forwarded-for') || '').split(',')[0].trim().replace(/:\d+$/, '');
  const now = Date.now();
  if (tries.size > 5000) tries.clear();
  const recent = (tries.get(ip) || []).filter(t => now - t < 600_000);
  if (recent.length >= 10) throw new P.PaymentError('Demasiados intentos. Espera unos minutos.', 429);
  tries.set(ip, [...recent, now]);
}

/** La página pregunta si ya se cobra; si no, conserva el aviso de registro. */
app.http('donationsStatus', { route: 'donations/status', methods: ['GET'], authLevel: 'anonymous',
  handler: handler(async () => { const { live, test } = P.config(); return { live, test }; }) });

app.http('donationsCheckout', { route: 'donations/checkout', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async (req, context) => {
    const body = await readJson(req);
    const cfg = P.config();
    if (!cfg.live && !(cfg.test && body?.test === true)) throw new P.PaymentError('Los pagos en línea aún no están abiertos.', 503);
    const amount = P.parseAmount(body?.amount);
    throttle(req);
    const res = await fetch('https://api.stripe.com/v1/checkout/sessions', {
      method: 'POST',
      headers: { authorization: `Bearer ${cfg.key}`, 'content-type': 'application/x-www-form-urlencoded', 'stripe-version': '2026-12-16.endive' },
      body: P.checkoutParams({ amount, siteUrl: siteUrl(), test: cfg.test }),
      signal: AbortSignal.timeout(15_000),
    });
    const session = await res.json().catch(() => null);
    if (!res.ok || !session?.url) {
      context.error('Stripe rechazó la sesión de pago', res.status, session?.error?.type, session?.error?.code, session?.error?.message);
      throw new P.PaymentError('No pudimos abrir el pago. Intenta de nuevo en unos minutos.', 502);
    }
    return { url: session.url };
  }) });

/** Stripe avisa aquí cada pago confirmado o devuelto. Un error 5xx hace que Stripe reintente. */
app.http('donationsWebhook', { route: 'donations/webhook', methods: ['POST'], authLevel: 'anonymous',
  handler: handler(async req => {
    const { webhookSecret } = P.config();
    if (!webhookSecret) throw new P.PaymentError('Pagos sin configurar.', 503);
    const change = P.donationChange(P.verifyWebhook(await req.text(), req.headers.get('stripe-signature'), webhookSecret));
    if (!change) return { ignored: true };
    const current = await S.get(S.T.donations, 'd', change.id);
    // Stripe puede repetir avisos: un pago ya guardado no se reescribe (podría tener una devolución),
    // y solo se registran devoluciones de pagos nuestros.
    if (change.type === 'paid' ? current : !current) return { ignored: true };
    await S.upsert(S.T.donations, { partitionKey: 'd', rowKey: change.id, ...change.row });
    return { ok: true };
  }) });
