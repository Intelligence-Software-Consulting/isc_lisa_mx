// Apoyos económicos en la web con Stripe Checkout: reglas puras (sin red ni Azure) para probarlas con `node --test`.
'use strict';
const crypto = require('node:crypto');

const LIMITS = Object.freeze({ min: 19, max: 50000 }); // MXN. 19 es el apoyo más chico de las apps.
// La cuenta de Stripe de ISC es compartida (vemiinvitación, IRIS, Konyeka). Cada producto marca sus pagos con
// metadata.product e ignora los avisos de los demás.
const PRODUCT = 'lisa';

class PaymentError extends Error { constructor(message, status = 400) { super(message); this.status = status; } }

/** live = cobra de verdad; test = llaves de prueba, solo visibles con ?pagos=prueba. */
function config(env = process.env) {
  const key = env.STRIPE_SECRET_KEY || '', webhookSecret = env.STRIPE_WEBHOOK_SECRET || '';
  const ready = Boolean(key && webhookSecret);
  return { key, webhookSecret, live: ready && /^(sk|rk)_live_/.test(key), test: ready && /^(sk|rk)_test_/.test(key) };
}

/** Monto en pesos enteros. */
function parseAmount(v) {
  const n = typeof v === 'number' ? v : typeof v === 'string' && /^\d{1,6}$/.test(v.trim()) ? Number(v) : NaN;
  if (!Number.isInteger(n)) throw new PaymentError('Escribe el monto en pesos, sin centavos.');
  if (n < LIMITS.min) throw new PaymentError(`El monto mínimo es de $${LIMITS.min} MXN.`);
  if (n > LIMITS.max) throw new PaymentError('Para un apoyo mayor a $50,000 MXN, escríbenos a contacto@iscit.com.mx.');
  return n;
}

/** Parámetros de POST /v1/checkout/sessions. */
function checkoutParams({ amount, siteUrl, test = false }) {
  const back = state => `${siteUrl}/?apoyo=${state}${test ? '&pagos=prueba' : ''}#apoya`;
  return new URLSearchParams({
    mode: 'payment', submit_type: 'pay', locale: 'es-419',
    'adaptive_pricing[enabled]': 'false',
    // La cuenta de Stripe es de todo ISC: nombre, color y logo de LISA van en cada pago, sin tocar la cuenta.
    'branding_settings[display_name]': 'LISA Mx', 'branding_settings[button_color]': '#d9121b',
    'branding_settings[icon][type]': 'url', 'branding_settings[icon][url]': `${siteUrl}/assets/img/stripe-lisa.png`,
    'line_items[0][quantity]': '1',
    'line_items[0][price_data][currency]': 'mxn',
    'line_items[0][price_data][unit_amount]': String(amount * 100),
    'line_items[0][price_data][product_data][name]': 'Apoyo al desarrollo de LISA Mx',
    'line_items[0][price_data][product_data][description]': 'Aportación voluntaria a Intelligence Software Consulting. No es un donativo deducible de impuestos.',
    'metadata[product]': PRODUCT, 'payment_intent_data[metadata][product]': PRODUCT,
    'payment_intent_data[statement_descriptor_suffix]': 'LISA MX', // estado de cuenta: «<prefijo ISC>* LISA MX»
    success_url: back('gracias'), cancel_url: back('cancelado'),
  });
}

/** Comprueba que el aviso venga de Stripe (encabezado Stripe-Signature) y lo devuelve como objeto. */
function verifyWebhook(rawBody, header, secret, nowMs = Date.now()) {
  const parts = String(header || '').split(',').map(p => p.trim().split('='));
  const t = parts.find(([k]) => k === 't')?.[1];
  const signatures = parts.filter(([k]) => k === 'v1').map(([, v]) => Buffer.from(v || '', 'hex'));
  const expected = crypto.createHmac('sha256', secret).update(`${t}.${rawBody}`).digest();
  const ok = signatures.some(s => s.length === expected.length && crypto.timingSafeEqual(s, expected));
  if (!ok || !(Math.abs(nowMs / 1000 - Number(t)) <= 300)) throw new PaymentError('Firma no válida.');
  return JSON.parse(rawBody);
}

/**
 * Convierte un aviso de Stripe en un cambio de la tabla Donations, o null si no nos toca.
 * paid: pago confirmado (tarjeta al momento; OXXO y transferencia cuando se completan). refund: devolución total o parcial.
 */
function donationChange(event) {
  const o = event?.data?.object || {};
  const status = event.livemode ? 'paid' : 'test'; // los pagos de prueba no suman en el panel
  if (['checkout.session.completed', 'checkout.session.async_payment_succeeded'].includes(event.type)) {
    if (o.metadata?.product !== PRODUCT || o.payment_status !== 'paid' || o.currency !== 'mxn' || !o.payment_intent) return null;
    return { type: 'paid', id: o.payment_intent, row: { channel: 'web', provider: 'stripe', amountMxn: o.amount_total / 100, status, createdAt: new Date(event.created * 1000).toISOString() } };
  }
  if (event.type === 'charge.refunded' && o.payment_intent) {
    const left = (o.amount - o.amount_refunded) / 100;
    return { type: 'refund', id: o.payment_intent, row: { amountMxn: left, refundedMxn: o.amount_refunded / 100, ...(left <= 0 ? { status: 'refunded' } : {}) } };
  }
  return null;
}

module.exports = { LIMITS, PaymentError, config, parseAmount, checkoutParams, verifyWebhook, donationChange };
