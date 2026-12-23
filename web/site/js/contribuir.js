// LISA Mx · grabar señas en el navegador (contribuir.html).
// MediaPipe corre AQUÍ, en el equipo de la persona: la imagen de la cámara se analiza y se descarta. Solo sale de aquí
// el CSV de puntos que la persona revisa y confirma (POST /api/web/takes). Nunca se guarda ni se envía video.
import { Framing, Take, LANDSCAPE, toFrame, measure, problem, toCsv, replay } from './contribuir-core.js';

const $ = s => document.querySelector(s);
const MP = '/assets/mediapipe/1.5.0/';
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const norm = s => s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().trim();
const wait = ms => new Promise(r => setTimeout(r, ms));
// Las señas se graban SOLO desde el celular: otra persona graba con la cámara trasera, igual que en la app (decisión de
// ISC, 22-dic-2026). En computadora o tableta esta página sirve para ver el avance, proponer palabras y borrar tomas.
const PHONE = /iphone|ipod|android.*mobile/i.test(navigator.userAgent);

// ---------- Servidor ----------
async function api(path, { method = 'GET', body } = {}) {
  const headers = { accept: 'application/json', 'x-lisa-web': '1' };
  if (body) headers['content-type'] = 'application/json';
  let r;
  try { r = await fetch('/api/' + path, { method, headers, body: body && JSON.stringify(body) }); }
  catch { throw Object.assign(new Error('No hay conexión. Revisa tu internet e intenta de nuevo.'), { status: 0 }); }
  const j = await r.json().catch(() => ({}));
  if (!r.ok) throw Object.assign(new Error(j.error || 'Algo salió mal. Intenta de nuevo.'), { status: r.status });
  return j;
}

let rules, me, catalog = [], assigned = [], clips = [], sugs = [];
const takesOf = t => clips.filter(c => (t.kind === 'suggestion' ? c.suggestionId === t.id : c.kind === 'vocabulary' && c.label === t.id)).length;
const wordOf = id => catalog.find(w => w.id === id)?.word || id.replace(/_/g, ' ');

function gate(title, text, cta, href) {
  $('#gate').hidden = false; $('#dash').hidden = true;
  $('#gate-t').textContent = title; $('#gate-p').textContent = text;
  const a = $('#gate-a'); a.hidden = !cta;
  if (cta) { a.textContent = cta; a.href = href; }
}
const LOGIN = '/.auth/login/google?post_login_redirect_uri=/contribuir.html';

async function start() {
  let p = null;
  try { const r = await fetch('/.auth/me'); p = (await r.json()).clientPrincipal; } catch { }
  $('#logout').hidden = !p;
  if (!p || p.identityProvider !== 'google')
    return gate('Graba tus señas', 'Entra con la cuenta de Google con la que te registraste. Si aún no tienes registro, lo haces en un par de minutos.', 'Continuar con Google', LOGIN);
  try {
    const s = await api('web/session');
    rules = s.rules; me = s.contributor;
    if (!me) return gate('Falta tu registro', 'Cuéntanos un poco de ti y acepta el consentimiento de uso de tus señas. Después vuelves aquí a grabar.', 'Registrarme como signante', '/registro.html?ruta=signante');
    if (me.ruta === 'apoyo') return gate('Súmate también como signante', 'Tu registro es solo de apoyo económico. Para grabar señas necesitamos tu consentimiento de uso de tus señas.', 'Quiero grabar señas', '/registro.html?ruta=ambos');
    if (me.needsConsent) return gate('Actualizamos el consentimiento', 'Ahora también puedes grabar desde la web. Revisa y acepta la nueva versión para continuar.', 'Revisar y aceptar', '/registro.html?ruta=' + me.ruta);
    if (me.status !== 'active') return gate('Tu registro está en revisión', 'Te avisaremos por correo cuando puedas grabar señas. ¡Gracias por sumarte!');
    $('#on-phone').hidden = PHONE; $('#lead').hidden = !PHONE;
    await refresh();
    $('#gate').hidden = true; $('#dash').hidden = false;
  } catch (e) { gate('No pudimos conectar', e.message, 'Reintentar', '/contribuir.html'); }
}

async function refresh() {
  const [a, c, s, v] = await Promise.all([api('web/assignments?limit=12'), api('web/clips'), api('web/suggestions'), catalog.length ? null : api('vocabulary/catalog')]);
  assigned = a.assignments; clips = c.clips; sugs = s.suggestions;
  if (v) catalog = v.words;
  paint();
}

// ---------- Lista de palabras ----------
const dots = n => `<span class="dots" aria-hidden="true">${Array.from({ length: rules.maxTakesPerLabel }, (_, i) => `<i class="${i < n ? 'on' : ''}"></i>`).join('')}</span>`;
function row(t) {
  const n = takesOf(t), full = n >= rules.maxTakesPerLabel;
  if (!PHONE) return `<li><div class="w"><span>${esc(t.word)}<small>${full ? 'Completa ✓' : `${n} de ${rules.maxTakesPerLabel} tomas`}</small></span>${dots(n)}</div></li>`;
  return `<li><button type="button" class="w" data-kind="${t.kind}" data-id="${esc(t.id)}" ${full ? 'disabled' : ''}><span>${esc(t.word)}<small>${full ? 'Completa ✓' : `${n} de ${rules.maxTakesPerLabel} tomas`}</small></span>${dots(n)}</button></li>`;
}
function paintWords() {
  const q = norm($('#q').value);
  const list = q ? catalog.filter(w => norm(w.word).includes(q)).slice(0, 40).map(w => w.id) : assigned.map(a => a.label);
  $('#q-hint').textContent = q ? (list.length ? '' : 'Esa palabra todavía no está. Puedes proponerla.') : 'Estas son las que más le hacen falta a LISA.';
  $('#words').innerHTML = list.map(id => row({ kind: 'vocabulary', id, word: wordOf(id) })).join('');
}
const STATUS = { accepted: 'Aceptada, ya está en el vocabulario', rejected: 'No se agregó por ahora' };
function paint() {
  const by = {};
  for (const c of clips) (by[c.kind === 'suggestion' ? 's:' + c.suggestionId : 'v:' + c.label] ||= []).push(c);
  const done = Object.values(by).filter(x => x.length >= rules.minTakesPerLabel).length;
  $('#me').textContent = `${me.contributorCode} · ${done} ${done === 1 ? 'palabra completa' : 'palabras completas'} · ${clips.length} ${clips.length === 1 ? 'toma' : 'tomas'}`;
  paintWords();
  $('#sugs').innerHTML = sugs.map(s => (STATUS[s.status]
    ? `<li><div class="w"><span>${esc(s.word)}<small>${STATUS[s.status]}</small></span></div></li>` : row({ kind: 'suggestion', id: s.id, word: s.word }))).join('');
  $('#mine').innerHTML = Object.entries(by).map(([k, list]) => {
    const id = k.slice(2), word = k[0] === 's' ? sugs.find(s => s.id === id)?.word || id : wordOf(id);
    return `<li><div class="w"><span>${esc(word)}</span><span class="takes">${list.map((c, i) => `<button type="button" class="take-del" data-del="${esc(c.id)}" aria-label="Borrar la toma ${i + 1} de ${esc(word)}">Toma ${i + 1} ✕</button>`).join('')}</span></div></li>`;
  }).join('') || '<li><div class="w"><span class="muted">Aún no has enviado tomas.</span></div></li>';
}
const showErr = (el, msg) => { el.textContent = msg || ''; el.hidden = !msg; };

function ask(title, text, ok) {
  $('#ask-t').textContent = title; $('#ask-p').textContent = text; $('#ask-ok').textContent = ok;
  const d = $('#ask'); d.showModal();
  return new Promise(res => {
    let yes = false;
    $('#ask-ok').onclick = () => { yes = true; d.close(); };
    $('#ask-no').onclick = () => d.close();
    d.onclose = () => res(yes);
  });
}

$('#q').addEventListener('input', paintWords);
document.addEventListener('click', async ev => {
  const w = ev.target.closest('button.w'), del = ev.target.closest('[data-del]');
  if (w) {
    const id = w.dataset.id;
    openRecorder({ kind: w.dataset.kind, id, word: w.dataset.kind === 'suggestion' ? sugs.find(s => s.id === id)?.word || id : wordOf(id) });
  } else if (del && await ask('¿Borrar esta toma?', 'Se borra del servidor y podrás grabarla de nuevo.', 'Borrar')) {
    try { await api('web/clips/' + encodeURIComponent(del.dataset.del), { method: 'DELETE' }); await refresh(); showErr($('#err')); } catch (e) { showErr($('#err'), e.message); }
  }
});
$('#sug').addEventListener('submit', async ev => {
  ev.preventDefault();
  const word = $('#s-word').value.trim(), btn = $('#s-send');
  if (word.length < 2) return showErr($('#s-err'), 'Escribe la palabra que quieres proponer.');
  btn.disabled = true; showErr($('#s-err')); showErr($('#s-ok'));
  try {
    const r = await api('web/suggestions', { method: 'POST', body: { word, meaning: $('#s-mean').value, region: $('#s-reg').value } });
    ev.target.reset();
    await refresh();
    if (!PHONE) showErr($('#s-ok'), `¡Gracias! Propusiste «${word}». Para grabarla, abre esta página en tu celular.`);
    else if (await ask(`¡Gracias! Propusiste «${word}»`, 'Si la grabas ahora, ISC podrá ver también cómo se hace la seña.', 'Grabarla ahora')) openRecorder({ kind: 'suggestion', id: r.suggestionId, word });
  } catch (e) { showErr($('#s-err'), e.message); } finally { btn.disabled = false; }
});
$('#revoke').addEventListener('click', async () => {
  if (!await ask('¿Retirar tu participación?', 'Se borran todas tus tomas y tu registro. No se puede deshacer.', 'Retirar y borrar mis tomas')) return;
  try { await api('contributors/me', { method: 'DELETE' }); gate('Listo, borramos tus tomas y tu registro', 'Gracias por el tiempo que le diste a LISA.', 'Volver al inicio', '/'); }
  catch (e) { showErr($('#err'), e.message); }
});

// ---------- Detector ----------
let mp, guidance;
/** GPU primero; si no arranca o va lenta, CPU. Las opciones son las de model_contract.v1.json -> landmarker.mobile_options. */
async function makeDetector(delegate) {
  mp ||= await import(MP + 'vision_bundle.js');
  const files = { wasmLoaderPath: MP + 'vision_wasm_internal.js', wasmBinaryPath: MP + 'vision_wasm_internal.wasm' };
  return mp.HolisticLandmarker.createFromOptions(files, {
    baseOptions: { modelAssetPath: MP + 'holistic_landmarker.task', delegate }, runningMode: 'VIDEO',
    minPoseDetectionConfidence: 0.85, minFaceDetectionConfidence: 0.85, minPosePresenceConfidence: 0.25,
    minFacePresenceConfidence: 0.25, minHandLandmarksConfidence: 0.25, outputFaceBlendshapes: false, outputPoseSegmentationMasks: false,
  });
}

function deviceName(delegate) {
  const u = navigator.userAgent;
  const b = u.match(/(Edg|OPR|Firefox|FxiOS|CriOS|Chrome)\/(\d+)/) || u.match(/(Version)\/(\d+)/) || [];
  const name = { Edg: 'Edge', OPR: 'Opera', FxiOS: 'Firefox', CriOS: 'Chrome', Version: 'Safari' }[b[1]] || b[1] || 'Navegador';
  const os = /android/i.test(u) ? 'Android' : 'iPhone';
  return `Web ${name} ${b[2] || ''} ${os} ${delegate}`;
}

// ---------- Grabadora ----------
const PROBLEMS = {
  short: 'La toma fue muy corta. Pide que haga la seña completa, sin prisa.',
  long: 'La toma pasó de 4 segundos. La seña debe empezar al terminar la cuenta.',
  fps: 'El celular procesó muy pocos cuadros. Cierra otras aplicaciones y busca más luz.',
  body: 'No se vio bien el cuerpo. Aléjate un poco.',
  hands: 'No se vieron las manos. Pide que las suba un poco.',
  left: 'La persona salió de la silueta durante la seña. Vamos otra vez.',
  turned: 'El celular giró durante la toma. Mantenlo en la misma posición.',
};

let R = null; // grabación abierta
const total = () => R.sent + R.takes.length;

function big(text, cls = '') { const b = $('#big'); b.className = 'rec-big ' + cls; b.innerHTML = text ? `<span>${esc(text)}</span>` : ''; }
function panel(html, card = false) { const p = $('#panel'); p.className = 'rec-panel' + (card ? ' card' : ''); p.innerHTML = html; }
function paintDots() { $('#rec-dots').outerHTML = dots(total()).replace('class="dots"', 'class="dots" id="rec-dots"'); }

async function openRecorder(target) {
  if (R || !PHONE) return;
  R = { target, sent: takesOf(target), takes: [], phase: 'intro', stops: [], delegate: 'GPU', times: [], alive: true };
  $('#rec-w').textContent = target.word; paintDots(); big(''); $('#bar').hidden = true;
  $('#rec').showModal();
  panel(`<h3>Vas a grabar «${esc(target.word)}»</h3><ul>${['Pide a otra persona que te grabe con la cámara trasera, de preferencia con el teléfono horizontal.', 'Quien graba: mantén a la persona dentro de la silueta y toca Grabar cuando esté en verde.', `Son ${rules.maxTakesPerLabel - R.sent} tomas. Al final las revisan y deciden si las envían.`].map(x => `<li>${x}</li>`).join('')}</ul>
    <p>El video no se guarda ni sale de este equipo. Solo se envían los puntos del cuerpo y las manos.</p>
    <button class="btn btn-red" type="button" data-do="begin">Empezar</button>`, true);
}

function closeRecorder() {
  if (!R) return;
  R.alive = false; clearInterval(R.timer);
  R.stops.forEach(f => f());
  R.stream?.getTracks().forEach(t => t.stop());
  R.detector?.close();
  $('#cam').srcObject = null; $('#rec').classList.remove('live');
  R = null; $('#rec').close();
  refresh().catch(e => showErr($('#err'), e.message));
}
async function tryClose() {
  const pending = R?.takes.length;
  if (!pending || await ask('¿Salir sin enviar?', `Tienes ${pending} ${pending === 1 ? 'toma' : 'tomas'} sin enviar y se van a perder.`, 'Salir')) closeRecorder();
}
$('#rec-x').addEventListener('click', tryClose);
$('#rec').addEventListener('cancel', ev => { ev.preventDefault(); tryClose(); });
addEventListener('beforeunload', ev => { if (R?.takes.length) ev.preventDefault(); });

function fatal(msg) {
  R.phase = 'error'; big(''); $('#bar').hidden = true;
  panel(`<h3>No pudimos grabar</h3><p>${esc(msg)}</p><button class="btn btn-light" type="button" data-do="close">Cerrar</button>`, true);
}

async function openCamera() {
  R.stream?.getTracks().forEach(t => t.stop());
  const video = { facingMode: { exact: 'environment' }, width: { ideal: 1280 }, height: { ideal: 720 }, frameRate: { ideal: 30 } };
  const session = R, stream = await navigator.mediaDevices.getUserMedia({ video, audio: false });
  if (!session.alive) { stream.getTracks().forEach(t => t.stop()); return; }
  R.stream = stream;
  const cam = $('#cam'); cam.srcObject = stream;
  await cam.play();
}
const CAMERA_ERRORS = {
  NotAllowedError: 'Permite el uso de la cámara en la configuración de tu navegador y vuelve a intentar.',
  NotFoundError: 'No encontramos la cámara de este celular.',
  NotReadableError: 'Otra aplicación está usando la cámara. Ciérrala y vuelve a intentar.',
  OverconstrainedError: 'No encontramos la cámara trasera de este celular. Intenta con otro celular.',
};

async function begin() {
  const session = R;
  if (!navigator.mediaDevices?.getUserMedia) return fatal('Tu navegador no permite usar la cámara. Actualízalo o usa la app.');
  R.phase = 'loading'; panel(''); big('Abriendo la cámara…', 'low');
  try { await openCamera(); } catch (e) { return session.alive && fatal(CAMERA_ERRORS[e.name] || 'No se pudo abrir la cámara.'); }
  if (!session.alive) return;
  big('Preparando el detector…', 'low');
  try {
    guidance ||= await (await fetch('/data/framing_guidance.v1.json')).json();
    let det;
    try { det = await makeDetector('GPU'); } catch { session.delegate = 'CPU'; session.triedCpu = true; det = await makeDetector('CPU'); }
    if (!session.alive) return det.close();
    session.detector = det;
  } catch { return session.alive && fatal('No se pudo cargar el detector de manos y cuerpo. Revisa tu conexión e intenta de nuevo.'); }
  R.framing = new Framing(guidance);
  framing();
  loop(session);
}

/** Un cuadro a la vez: si el equipo va lento se saltan cuadros, nunca se acumulan. */
function loop(session) {
  const cam = $('#cam'), luma = document.createElement('canvas'); luma.width = 32; luma.height = 18;
  const lg = luma.getContext('2d', { willReadFrequently: true });
  let lastMs = 0, n = 0, light = null, lastT = -1;
  const next = () => { if (session.alive) (cam.requestVideoFrameCallback ? cam.requestVideoFrameCallback.bind(cam) : requestAnimationFrame)(step); };
  const step = () => {
    if (!session.alive) return;
    if (session.detector && cam.videoWidth && cam.currentTime !== lastT && !['review', 'sending', 'complete', 'error'].includes(session.phase)) {
      lastT = cam.currentTime;
      const ms = Math.max(lastMs + 1, Math.round(performance.now())); lastMs = ms;
      if (n++ % 10 === 0) {
        lg.drawImage(cam, 0, 0, 32, 18);
        const d = lg.getImageData(0, 0, 32, 18).data; let s = 0;
        for (let i = 0; i < d.length; i += 4) s += 0.299 * d[i] + 0.587 * d[i + 1] + 0.114 * d[i + 2];
        light = s / (d.length / 4) / 255;
      }
      try { onFrame(toFrame(session.detector.detectForVideo(cam, ms), ms / 1000), cam.videoWidth, cam.videoHeight, light); }
      catch (e) { console.error(e); return fatal('El detector se detuvo. Cierra y vuelve a intentar.'); }
      speed(session, ms);
    }
    next();
  };
  next();
}

/** Si en 3 s no se alcanzan los cuadros por segundo que pide el servidor, prueba con CPU; si tampoco, avisa. */
async function speed(session, ms) {
  if (session.checked || session.phase !== 'framing') { session.times = []; return; }
  const T = session.times; T.push(ms);
  // El primer segundo no cuenta: el detector todavía está calentando.
  if (T.at(-1) - T[0] < 4000) return;
  const w = T.filter(t => t >= T[0] + 1000), fps = (w.length - 1) / ((w.at(-1) - w[0]) / 1000);
  session.times = [];
  if (fps >= rules.minFps) { session.checked = true; return; }
  await slower(session);
}
/** GPU lenta: cambia a CPU. Si ya se probó, este equipo no alcanza para grabar. */
async function slower(session) {
  if (session.triedCpu) return fatal('Este equipo procesa muy pocos cuadros por segundo para grabar bien. Cierra otras aplicaciones o contribuye desde la app LISA Mx.');
  session.triedCpu = true; session.delegate = 'CPU'; session.checked = false;
  const old = session.detector; session.detector = null; old.close();
  try { const d = await makeDetector('CPU'); if (session.alive) session.detector = d; else d.close(); } catch { if (session.alive) fatal('No se pudo cargar el detector.'); }
}

function onFrame(f, w, h, luma) {
  const landscape = w > h, busy = R.phase === 'countdown' || R.phase === 'recording';
  if (busy && R.size !== w + 'x' + h) return fail('turned');
  R.w = w; R.h = h;
  R.framing.update(f, { landscape, luma, ignoreHands: busy });
  drawGuide(landscape, w, h);
  const ok = R.framing.ready;
  if (R.phase === 'framing') {
    if (performance.now() > (R.quietUntil || 0)) big(ok ? '' : R.framing.state === 'stabilizing' ? 'Quédate así…' : issueText(R.framing.issue), 'low');
    const b = $('#panel [data-do=take]'); if (b) b.disabled = !ok;
  } else if (R.phase === 'countdown' && !ok) { clearInterval(R.timer); framing(); }
  else if (R.phase === 'recording') {
    if (!ok) return fail('left');
    if (R.take.push(f)) return finish();
    $('#bar i').style.width = Math.min(100, (R.take.elapsed / R.take.max) * 100) + '%';
    // Nadie empezó a signar: no se espera para siempre.
    if (!R.take.frames.length && performance.now() - R.t0 > 4000) fail('hands');
  }
}
const issueText = id => guidance.issues.find(x => x.id === id).message_back_es; // se dirige a quien graba

/** Silueta en el mismo rectángulo que ocupa el video. Colores: blanco, y verde cuando el encuadre es correcto. */
function drawGuide(landscape, w, h) {
  const c = $('#guide'), box = c.getBoundingClientRect(), k = devicePixelRatio || 1;
  if (c.width !== Math.round(box.width * k) || c.height !== Math.round(box.height * k)) { c.width = Math.round(box.width * k); c.height = Math.round(box.height * k); }
  const g = c.getContext('2d'); g.clearRect(0, 0, c.width, c.height);
  const s = Math.min(c.width / w, c.height / h), W = w * s, H = h * s, ox = (c.width - W) / 2, oy = (c.height - H) / 2;
  const G = landscape ? LANDSCAPE : guidance.portrait.geometry;
  const X = x => ox + x * W, Y = y => oy + y * H;
  const sw = (G.left_shoulder_x - G.right_shoulder_x) * W, cx = X((G.left_shoulder_x + G.right_shoulder_x) / 2), sy = Y(G.shoulder_y);
  const st = R.framing.state;
  g.strokeStyle = st === 'ready' ? '#34C759' : st === 'stabilizing' ? 'rgba(255,255,255,.95)' : 'rgba(255,255,255,.55)';
  g.lineWidth = (st === 'ready' ? 7 : 4) * k; g.lineJoin = g.lineCap = 'round';
  g.beginPath(); g.ellipse(cx, Y(G.nose_y), sw * 0.33, sw * 0.44, 0, 0, Math.PI * 2); g.stroke();
  const o = sw * 0.64, b = Y(G.hips_y);
  g.beginPath(); g.moveTo(cx - o, b); g.lineTo(cx - o, sy + sw * 0.16);
  g.quadraticCurveTo(cx - o, sy - sw * 0.1, cx - sw * 0.24, sy - sw * 0.16); g.moveTo(cx + sw * 0.24, sy - sw * 0.16);
  g.quadraticCurveTo(cx + o, sy - sw * 0.1, cx + o, sy + sw * 0.16); g.lineTo(cx + o, b); g.stroke();
}

function framing(notice) {
  R.phase = 'framing'; R.framing.reset(); $('#rec').classList.remove('live'); $('#bar').hidden = true;
  if (notice) { big(notice, 'low'); R.quietUntil = performance.now() + 2200; }
  panel(`<button class="btn btn-red" type="button" data-do="take" disabled>Grabar toma ${total() + 1}</button>`);
}
function countdown() {
  R.phase = 'countdown'; R.size = R.w + 'x' + R.h; panel('');
  let n = 3; big(n, 'n');
  R.timer = setInterval(() => {
    if (--n > 0) return big(n, 'n');
    clearInterval(R.timer);
    R.phase = 'recording'; R.take = new Take(rules, R.h / R.w); R.t0 = performance.now();
    big(''); $('#rec').classList.add('live'); $('#bar i').style.width = 0; $('#bar').hidden = false;
    panel('<button class="btn btn-light" type="button" data-do="stop">Detener</button>');
  }, 1000);
}
async function fail(why) {
  const session = R;
  clearInterval(R.timer); $('#rec').classList.remove('live'); $('#bar').hidden = true;
  R.phase = 'problem'; big(PROBLEMS[why], 'low'); panel('');
  // La toma salió con pocos cuadros: repetirla igual daría lo mismo.
  await Promise.all([wait(3500), why === 'fps' && slower(session)]);
  if (session.alive && session.phase === 'problem') framing();
}
function finish() {
  const frames = R.take.finish(), m = measure(frames), why = problem(m, rules);
  if (why) return fail(why);
  R.takes.push({ frames, m, w: R.w, h: R.h });
  $('#rec').classList.remove('live'); $('#bar').hidden = true; paintDots();
  if (total() >= rules.maxTakesPerLabel) return review();
  framing(`Toma ${total()} lista`);
}

function review(msg) {
  R.phase = 'review'; big(''); R.stops.forEach(f => f()); R.stops = [];
  const n = R.takes.length;
  panel(`<h3>Revisa antes de enviar</h3><p>Esto es todo lo que se envía: puntos, nunca tu imagen.</p>
    <div class="rev">${R.takes.map((t, i) => `<figure><canvas role="img" aria-label="Animación de los puntos de la toma ${R.sent + i + 1}"></canvas><figcaption>Toma ${R.sent + i + 1} · ${(t.m.durationMs / 1000).toFixed(1)} s</figcaption><button class="btn btn-ghost" type="button" data-redo="${i}">Repetir</button></figure>`).join('')}</div>
    ${msg ? `<p class="ctb-err" role="alert">${esc(msg)}</p>` : ''}
    <button class="btn btn-red" type="button" data-do="send">Enviar ${n} ${n === 1 ? 'toma' : 'tomas'}</button>`, true);
  document.querySelectorAll('.rev canvas').forEach((c, i) => R.stops.push(replay(c, R.takes[i].frames, { aspect: R.takes[i].h / R.takes[i].w })));
}

async function send() {
  const session = R, { target } = R;
  R.phase = 'sending'; R.stops.forEach(f => f()); R.stops = [];
  panel('<h3>Enviando…</h3>', true);
  while (session.takes.length) {
    const t = session.takes[0];
    try {
      await api('web/takes', { method: 'POST', body: {
        kind: target.kind, label: target.kind === 'vocabulary' ? target.id : undefined, suggestionId: target.kind === 'suggestion' ? target.id : undefined,
        durationMs: t.m.durationMs, fps: Math.round(t.m.fps * 100) / 100, validFrameRatio: Math.round(t.m.validFrameRatio * 1000) / 1000,
        imageWidth: t.w, imageHeight: t.h, camera: 'back', device: deviceName(session.delegate), appVersion: 'web-1',
        csv: toCsv(t.frames, session.sent + 1, target.id),
      } });
    } catch (e) { if (session.alive) review(e.message); return; }
    session.takes.shift(); session.sent++;
  }
  if (!session.alive) return;
  session.phase = 'complete'; session.stream.getTracks().forEach(x => x.stop());
  panel(`<h3>¡«${esc(target.word)}» completa!</h3><p>Gracias, tus tomas ya ayudan a LISA con esta palabra.</p><button class="btn btn-light" type="button" data-do="close">Elegir otra palabra</button>`, true);
}

$('#panel').addEventListener('click', ev => {
  const b = ev.target.closest('button'); if (!b || !R) return;
  if (b.dataset.redo) { R.stops.forEach(f => f()); R.stops = []; R.takes.splice(+b.dataset.redo, 1); paintDots(); return framing(); }
  ({ begin, send, close: closeRecorder, take: () => R.framing.ready && countdown(), stop: () => R.phase === 'recording' && finish() })[b.dataset.do]?.();
});

start();
