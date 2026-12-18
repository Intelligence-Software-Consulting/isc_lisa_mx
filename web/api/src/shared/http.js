'use strict';
/** Envuelve un handler: convierte errores conocidos en JSON con su estado y oculta los demás. */
function handler(fn) {
  return async (request, context) => {
    try {
      const body = await fn(request, context);
      return { status: body?.__status || 200, jsonBody: body?.__status ? body.body : body };
    } catch (e) {
      if (e.status) return { status: e.status, jsonBody: { error: e.message } };
      context.error(e);
      return { status: 500, jsonBody: { error: 'Algo salió mal de nuestro lado. Intenta más tarde.' } };
    }
  };
}
const created = body => ({ __status: 201, body });
const readJson = async req => { try { return await req.json(); } catch { return null; } };
module.exports = { handler, created, readJson };
