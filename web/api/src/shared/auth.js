// Identidad de quien llama.
// - Web: Azure Static Web Apps inyecta x-ms-client-principal (base64 JSON) tras /.auth/login/google.
// - App: envía el ID token de Google o Apple en X-Lisa-Id-Token. No usamos Authorization porque
//   Static Web Apps lo reserva para sus funciones administradas.
'use strict';
const { createRemoteJWKSet, jwtVerify } = require('jose');

const GOOGLE_JWKS = createRemoteJWKSet(new URL('https://www.googleapis.com/oauth2/v3/certs'));
const APPLE_JWKS = createRemoteJWKSet(new URL('https://appleid.apple.com/auth/keys'));

class AuthError extends Error { constructor(msg = 'Inicia sesión para continuar.') { super(msg); this.status = 401; } }

function webPrincipal(request) {
  const raw = request.headers.get('x-ms-client-principal');
  if (!raw) throw new AuthError();
  const p = JSON.parse(Buffer.from(raw, 'base64').toString('utf8'));
  if (!p?.userId) throw new AuthError();
  // SWA da un userId propio, distinto del 'sub' de Google. Para enlazar la cuenta web con la app
  // usamos el correo de Google (verificado por Google en ambos lados) como llave de identidad.
  const email = String(p.userDetails || '').toLowerCase();
  if (p.identityProvider !== 'google' || !email.includes('@')) throw new AuthError('Entra con tu cuenta de Google.');
  return { provider: 'google', subject: email, email };
}

async function appPrincipal(request) {
  const token = request.headers.get('x-lisa-id-token');
  if (!token) throw new AuthError();
  const [, payload] = token.split('.');
  const iss = JSON.parse(Buffer.from(payload || '', 'base64url').toString('utf8') || '{}').iss;
  try {
    if (iss === 'https://appleid.apple.com') {
      const { payload: c } = await jwtVerify(token, APPLE_JWKS, { issuer: iss, audience: process.env.APPLE_BUNDLE_ID });
      return { provider: 'apple', subject: c.sub, email: c.email || '' };
    }
    const audience = [process.env.GOOGLE_IOS_CLIENT_ID, process.env.GOOGLE_ANDROID_CLIENT_ID].filter(Boolean);
    const { payload: c } = await jwtVerify(token, GOOGLE_JWKS, { issuer: ['https://accounts.google.com', 'accounts.google.com'], audience });
    if (c.email_verified !== true || !c.email) throw new AuthError('Verifica tu correo de Google.');
    const email = String(c.email).toLowerCase();
    return { provider: 'google', subject: email, email };
  } catch (e) {
    if (e instanceof AuthError) throw e;
    throw new AuthError('Tu sesión expiró. Vuelve a entrar.');
  }
}

/**
 * Escrituras desde el sitio (/api/web/*): además de la sesión exigimos un encabezado propio. Otro sitio no puede
 * mandarlo sin permiso CORS, así que nadie puede enviar tomas a nombre de una persona con su sesión abierta.
 */
function webWritePrincipal(request) {
  if (request.headers.get('x-lisa-web') !== '1') throw Object.assign(new AuthError('Solicitud no válida.'), { status: 403 });
  return webPrincipal(request);
}

module.exports = { AuthError, webPrincipal, webWritePrincipal, appPrincipal };
