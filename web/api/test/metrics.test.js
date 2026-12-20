'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const M = require('../src/shared/metrics');

const UA = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)';

test('evento válido se limpia y se clasifica el dispositivo', () => {
  const e = M.sanitizeEvent({ name: 'store_click', props: { store: 'App Store', place: 'hero', extra: 'x' } }, { userAgent: UA });
  assert.deepEqual(e, { name: 'store_click', props: { store: 'ios', place: 'hero' }, device: 'móvil' });
});

test('eventos desconocidos, sin navegador o de robots se ignoran', () => {
  assert.equal(M.sanitizeEvent({ name: 'hack', props: {} }, { userAgent: UA }), null);
  assert.equal(M.sanitizeEvent({ name: 'page_view', props: {} }, { userAgent: 'Googlebot/2.1' }), null);
  assert.equal(M.sanitizeEvent({ name: 'page_view', props: {} }, { userAgent: '' }), null);
  assert.equal(M.sanitizeEvent({ name: 'store_click', props: { store: 'otra' } }, { userAgent: UA }), null);
});

test('el referente se reduce al dominio', () => {
  const e = M.sanitizeEvent({ name: 'page_view', props: { path: '/', ref: 'https://www.facebook.com/algo?x=1' } }, { userAgent: UA });
  assert.equal(e.props.ref, 'www.facebook.com');
});

test('el identificador de visitante cambia cada día', () => {
  const a = M.visitorHash({ ip: '1.2.3.4', userAgent: UA, date: '2026-12-18', salt: 's' });
  const b = M.visitorHash({ ip: '1.2.3.4', userAgent: UA, date: '2026-12-19', salt: 's' });
  assert.notEqual(a, b);
  assert.equal(a.length, 16);
});

test('solo cuentas Microsoft del tenant y en la lista reciben admin', () => {
  const env = { adminEmails: 'Admin@iscit.com.mx, otra@iscit.com.mx', tenantId: 'TID-1' };
  const aad = (email, tid = 'tid-1') => ({ identityProvider: 'aad', userDetails: email, claims: [{ typ: 'tid', val: tid }] });
  assert.deepEqual(M.rolesFor(aad('admin@iscit.com.mx'), env), ['admin']);
  assert.deepEqual(M.rolesFor(aad('admin@iscit.com.mx', 'otro'), env), []);
  assert.deepEqual(M.rolesFor(aad('nadie@iscit.com.mx'), env), []);
  assert.deepEqual(M.rolesFor({ ...aad('admin@iscit.com.mx'), identityProvider: 'google' }, env), []);
  assert.deepEqual(M.rolesFor(aad('admin@iscit.com.mx'), { adminEmails: '' }), []);
  const byClaim = { identityProvider: 'aad', userDetails: 'Admin Nombre', claims: [{ typ: 'tid', val: 'TID-1' }, { typ: 'preferred_username', val: 'otra@iscit.com.mx' }] };
  assert.deepEqual(M.rolesFor(byClaim, env), ['admin']);
});

test('isAdmin: solo Microsoft y correo en la lista', () => {
  const env = { adminEmails: 'Admin@iscit.com.mx' };
  assert.equal(M.isAdmin({ identityProvider: 'aad', userDetails: 'admin@iscit.com.mx' }, env), true);
  assert.equal(M.isAdmin({ identityProvider: 'google', userDetails: 'admin@iscit.com.mx' }, env), false);
  assert.equal(M.isAdmin({ identityProvider: 'aad', userDetails: 'otro@iscit.com.mx' }, env), false);
  assert.equal(M.isAdmin(null, env), false);
});

test('resumen: tráfico, embudos, apoyo y clips', () => {
  const now = new Date('2026-12-18T12:00:00Z');
  const ev = (d, name, v, extra = {}) => ({ partitionKey: d, name, v, ...extra });
  const events = [
    ev('2026-12-17', 'page_view', 'a', { path: '/', ref: 'facebook.com', device: 'móvil' }),
    ev('2026-12-18', 'page_view', 'a', { path: '/', device: 'móvil' }),
    ev('2026-12-18', 'page_view', 'a', { path: '/registro.html', ruta: 'signante' }),
    ev('2026-12-18', 'page_view', 'b', { path: '/', device: 'escritorio' }),
    ev('2026-12-18', 'store_click', 'a', { store: 'ios' }),
    ev('2026-12-18', 'store_click', 'b', { store: 'android' }),
    ev('2026-12-18', 'store_click', 'b', { store: 'android' }),
    ev('2026-12-18', 'signer_cta', 'a'), ev('2026-12-18', 'signer_cta', 'a'), ev('2026-12-18', 'signer_cta', 'b'),
    ev('2026-12-18', 'register_step', 'a', { step: '3', ruta: 'signante' }),
    ev('2026-12-18', 'donate_click', 'b', { amount: '50' }),
  ];
  const contributors = [
    { rowKey: 'S-1', ruta: 'signante', status: 'active', createdAt: '2026-12-18T10:00:00Z', perfil: '{"estado":"Jalisco"}' },
    { rowKey: 'S-2', ruta: 'apoyo', status: 'supporter', createdAt: '2026-12-18T10:00:00Z', perfil: '{"monto":"100"}' },
    { rowKey: 'S-3', ruta: 'ambos', status: 'revoked', createdAt: '2026-11-01T10:00:00Z', perfil: '{}' },
  ];
  const clips = [
    { partitionKey: 'S-1', status: 'accepted', kind: 'vocabulary', bytes: 1000, committedAt: '2026-12-01T00:00:00Z' },
    { partitionKey: 'S-1', status: 'accepted', kind: 'vocabulary', bytes: 2000, committedAt: '2026-12-18T00:00:00Z' },
    { partitionKey: 'S-1', status: 'rejected' },
  ];
  const s = M.summarize({ days: 7, events, contributors, clips, donations: [{ rowKey: 'p1', status: 'paid', amountMxn: 50, createdAt: '2026-12-18T00:00:00Z', channel: 'web' }], now });
  assert.equal(s.traffic.pageViews, 4);
  assert.equal(s.traffic.visitors, 3); // a el 17, a y b el 18
  assert.equal(s.traffic.daily.at(-1).visitors, 2);
  assert.deepEqual(s.traffic.referrers, [{ key: 'facebook.com', count: 1 }]);
  assert.equal(s.downloads.ios, 1); assert.equal(s.downloads.android, 2); assert.equal(s.downloads.visitors, 2);
  assert.deepEqual(s.signers.funnel.map(f => f.value), [2, 1, 1, 0, 1]);
  assert.equal(s.signers.total, 1); assert.equal(s.signers.revoked, 1); assert.equal(s.signers.recording, 1);
  assert.equal(s.support.pledgedMxn, 100); assert.equal(s.support.raisedMxn, 50);
  assert.deepEqual(s.support.funnel.map(f => f.value), [0, 1, 1, 1]);
  assert.equal(s.clips.accepted, 2); assert.equal(s.clips.bytes, 3000); assert.equal(s.clips.newInRange, 1);
  assert.deepEqual(s.clips.cumulative.at(0), { date: '2026-12-12', count: 1, bytes: 1000 });
  assert.deepEqual(s.clips.cumulative.at(-1), { date: '2026-12-18', count: 2, bytes: 3000 });
});
