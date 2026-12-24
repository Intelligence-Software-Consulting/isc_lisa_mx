'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const P = require('../src/shared/payments');

test('montos: los fijos y cualquier otro entero entre 19 y 50 mil pesos', () => {
  for (const n of [19, 49, 99, 199, 299, 137, 50000]) assert.equal(P.parseAmount(n), n);
  assert.equal(P.parseAmount('75'), 75);
  for (const bad of [10, 18, 0, -20, 50001, 10.5, '10.5', '', null, undefined, 'otro', NaN, Infinity, '1e3', [50], {}]) assert.throws(() => P.parseAmount(bad), P.PaymentError, String(bad));
});

test('la configuración distingue cobro real, prueba y apagado', () => {
  const c = (k, w) => { const { live, test: t } = P.config({ STRIPE_SECRET_KEY: k, STRIPE_WEBHOOK_SECRET: w }); return [live, t]; };
  assert.deepEqual(c('sk_live_x', 'whsec_x'), [true, false]);
  assert.deepEqual(c('rk_test_x', 'whsec_x'), [false, true]);
  assert.deepEqual(c('sk_live_x', ''), [false, false]); // sin webhook el panel no se enteraría del pago
  assert.deepEqual(c('', ''), [false, false]);
});

test('la sesión de pago cobra en centavos de peso y regresa al sitio', () => {
  const p = P.checkoutParams({ amount: 137, siteUrl: 'https://lisa.iscit.com.mx' });
  assert.equal(p.get('line_items[0][price_data][unit_amount]'), '13700');
  assert.equal(p.get('line_items[0][price_data][currency]'), 'mxn');
  assert.equal(p.get('success_url'), 'https://lisa.iscit.com.mx/?apoyo=gracias#apoya');
  // El logo de LISA, no el de la cuenta de ISC; el archivo debe publicarse con el sitio.
  assert.equal(p.get('branding_settings[icon][type]'), 'url');
  const icon = new URL(p.get('branding_settings[icon][url]'));
  assert.equal(icon.origin, 'https://lisa.iscit.com.mx');
  assert.ok(fs.existsSync(path.join(__dirname, '../../site', icon.pathname)));
  // Sin esta marca, vemiinvitación tomaría el pago como suyo (cuenta de Stripe compartida).
  assert.equal(p.get('metadata[product]'), 'lisa');
  assert.equal(p.get('payment_intent_data[metadata][product]'), 'lisa');
});

const sign = (body, t, secret = 'whsec_x') => `t=${t},v1=${crypto.createHmac('sha256', secret).update(`${t}.${body}`).digest('hex')},v0=00`;
test('solo se aceptan avisos firmados por Stripe y recientes', () => {
  const body = '{"type":"x"}', now = 1_800_000_000;
  assert.equal(P.verifyWebhook(body, sign(body, now), 'whsec_x', now * 1000).type, 'x');
  assert.throws(() => P.verifyWebhook(body + ' ', sign(body, now), 'whsec_x', now * 1000), P.PaymentError);
  assert.throws(() => P.verifyWebhook(body, sign(body, now, 'otra'), 'whsec_x', now * 1000), P.PaymentError);
  assert.throws(() => P.verifyWebhook(body, sign(body, now - 301), 'whsec_x', now * 1000), P.PaymentError);
  for (const h of [null, '', 't=1', 'v1=zz']) assert.throws(() => P.verifyWebhook(body, h, 'whsec_x', now * 1000), P.PaymentError);
});

test('avisos de Stripe a filas de Donations', () => {
  const session = (type, o = {}, livemode = true) => ({ type, livemode, created: 1_800_000_000, data: { object: { metadata: { product: 'lisa' }, payment_status: 'paid', currency: 'mxn', payment_intent: 'pi_1', amount_total: 5000, ...o } } });
  const paid = P.donationChange(session('checkout.session.completed'));
  assert.deepEqual([paid.type, paid.id, paid.row.amountMxn, paid.row.status, paid.row.channel], ['paid', 'pi_1', 50, 'paid', 'web']);
  assert.equal(P.donationChange(session('checkout.session.completed', { payment_status: 'unpaid' })), null); // OXXO aún sin pagar
  assert.equal(P.donationChange(session('checkout.session.async_payment_succeeded')).row.status, 'paid');
  for (const metadata of [{}, { product: 'vemi' }, { product: 'iris' }]) assert.equal(P.donationChange(session('checkout.session.completed', { metadata })), null); // otros cobros de ISC
  assert.equal(P.donationChange(session('checkout.session.completed', {}, false)).row.status, 'test');
  const refund = r => P.donationChange({ type: 'charge.refunded', livemode: true, created: 1, data: { object: { payment_intent: 'pi_1', amount: 5000, amount_refunded: r } } }).row;
  assert.deepEqual(refund(5000), { amountMxn: 0, refundedMxn: 50, status: 'refunded' });
  assert.deepEqual(refund(2000), { amountMxn: 30, refundedMxn: 20 });
});
