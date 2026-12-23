// LISA Mx · lógica de grabación en el navegador, sin DOM ni red (pruebas: api/test/web_contribuir.test.js).
// Réplica de la lógica de las apps (LisaCore / lisacore): mismos puntos, misma guía y mismo CSV.
// Contratos: contracts/contribution_contract.v1.json y contracts/framing_guidance.v1.json (copia en site/data/).

export const POSE = 0, LEFT = 100, RIGHT = 163, VALUES = 226;
const HAND = 63;

/** Medianas p50 de contracts/model_contract.v1.json -> camera.framing_reference (imagen horizontal sin espejo). */
export const LANDSCAPE = { nose_x: 0.506, nose_y: 0.291, right_shoulder_x: 0.42, left_shoulder_x: 0.602, shoulder_y: 0.472, hips_y: 0.962 };

/** Resultado de HolisticLandmarker -> 226 valores en el orden del modelo: POSE100 | LH63 | RH63. Bloque ausente = 0. */
export function toFrame(result, t) {
  const pose = result.poseLandmarks?.[0], lh = result.leftHandLandmarks?.[0], rh = result.rightHandLandmarks?.[0];
  const v = new Float32Array(VALUES);
  if (pose?.length >= 25) for (let i = 0; i < 25; i++) v.set([pose[i].x, pose[i].y, pose[i].z, pose[i].visibility ?? pose[i].presence ?? 1], i * 4);
  for (const [hand, at] of [[lh, LEFT], [rh, RIGHT]]) if (hand?.length === 21) hand.forEach((p, i) => v.set([p.x, p.y, p.z], at + i * 3));
  const hasPose = pose?.length >= 25, hands = (lh?.length === 21) + (rh?.length === 21);
  return { t, v, hasPose, hands, valid: hasPose && hands > 0 };
}

const joint = (f, i) => ({ x: f.v[i * 4], y: f.v[i * 4 + 1], c: f.v[i * 4 + 3] });

/** Guía de encuadre: evalúa cada cuadro y solo cambia de estado cuando el cambio se sostiene. */
export class Framing {
  constructor(guidance) { this.g = guidance; this.reset(); }
  reset() {
    this.state = 'searching'; this.issue = 'no_person';
    this.last = null; this.speed = 0; this.clean = null; this.trouble = null; this.cand = null; this.candAt = 0;
  }
  get ready() { return this.state === 'ready'; }

  issues(f, { landscape, luma }) {
    const th = this.g.thresholds, pos = landscape ? th : this.g.portrait.thresholds, out = new Set();
    if (luma != null && luma < th.min_mean_luma) out.add('low_light');
    const ok = i => { const j = f.hasPose ? joint(f, i) : null; return j && j.c >= th.min_joint_confidence ? j : null; };
    const nose = ok(0), ls = ok(11), rs = ok(12);
    if (!nose && !ls && !rs) { out.add('no_person'); this.last = null; return this.sort(out); }
    if (ls && rs) {
      const w = Math.abs(ls.x - rs.x), cx = (ls.x + rs.x) / 2, cy = (ls.y + rs.y) / 2;
      if (w > pos.shoulder_width_x.max) out.add('too_close');
      if (w < pos.shoulder_width_x.min) out.add('too_far');
      if (cx < pos.shoulder_center_x.min) out.add('move_left');
      if (cx > pos.shoulder_center_x.max) out.add('move_right');
      const p = this.last; this.last = { cx, cy, t: f.t };
      if (p) {
        const dt = f.t - p.t;
        if (dt > 0.001 && dt < 1) this.speed += Math.min(1, dt / 0.3) * (Math.hypot(cx - p.cx, cy - p.cy) / dt - this.speed);
      }
      if (this.speed > th.max_torso_speed_per_second) out.add('hold_steady');
    } else { out.add('center_face'); this.last = null; }
    if (nose) {
      if (nose.y < pos.nose_y.min) out.add('raise_phone');
      if (nose.y > pos.nose_y.max) out.add('lower_phone');
    } else out.add('center_face');
    if (f.hands < th.min_hands_visible) out.add('show_hands');
    return this.sort(out);
  }
  sort(set) {
    const p = Object.fromEntries(this.g.issues.map(i => [i.id, i.priority]));
    return [...set].sort((a, b) => p[a] - p[b]);
  }

  /** `ignoreHands`: durante la cuenta y la toma se permite empezar y terminar con las manos abajo. */
  update(f, opts) {
    let list = this.issues(f, opts);
    if (opts.ignoreHands) list = list.filter(i => i !== 'show_hands');
    const top = list[0], T = this.g.timing, t = f.t;
    if (top) {
      this.clean = null; this.trouble ??= t;
      if (this.ready && t - this.trouble < T.leave_ready_after_seconds && top !== 'no_person') return this.state;
      this.issue = this.debounce(top, t); this.state = 'searching';
      return this.state;
    }
    this.trouble = null; this.cand = null;
    if (this.ready) return this.state;
    this.clean ??= t;
    this.state = t - this.clean >= T.stable_seconds_to_ready ? 'ready' : 'stabilizing';
    return this.state;
  }
  debounce(issue, t) {
    if (this.state !== 'searching' || issue === this.issue || issue === 'no_person' || this.issue === 'no_person') { this.cand = null; return issue; }
    if (this.cand !== issue) { this.cand = issue; this.candAt = t; }
    if (t - this.candAt >= this.g.timing.message_min_hold_seconds) { this.cand = null; return issue; }
    return this.issue;
  }
}

/** Alguna muñeca en el espacio de signado (hasta 0.8 anchos de hombro por debajo de los hombros). */
export function handsRaised(v, aspect, depth = 0.8) {
  const lx = v[44], ly = v[45], rx = v[48], ry = v[49];
  if (!(lx || ly) || !(rx || ry)) return false;
  const w = Math.abs(lx - rx) / Math.max(aspect, 0.01);
  if (w <= 0) return false;
  return [LEFT, RIGHT].some(o => (v[o] || v[o + 1]) && (v[o + 1] - (ly + ry) / 2) / w < depth);
}

/** Una toma en curso: empieza con la primera mano visible y se corta al bajar las manos o al llegar al máximo. */
export class Take {
  constructor(rules, aspect) {
    this.min = rules.minDurationMs / 1000 + 0.1; this.max = rules.maxDurationMs / 1000 - 0.25;
    this.aspect = aspect; this.frames = []; this.saw = false; this.rest = null;
  }
  get elapsed() { return this.frames.length ? this.frames.at(-1).t - this.frames[0].t : 0; }
  /** Devuelve true cuando hay que detener. */
  push(f) {
    if (!this.frames.length && !f.valid) return false;
    this.frames.push(f);
    const e = this.elapsed;
    if (e >= this.max - 0.05) return true;
    if (handsRaised(f.v, this.aspect)) { this.saw = true; this.rest = null; return false; }
    if (!this.saw) return false;
    this.rest ??= e;
    return e >= this.min && e - this.rest >= 0.5;
  }
  /** Cuadros de la seña, sin los del final en los que ya no hay manos. */
  finish() {
    const fr = this.frames.slice();
    while (fr.length && !fr.at(-1).valid) fr.pop();
    return fr;
  }
}

export function measure(frames) {
  const n = frames.length, ms = n ? Math.round((frames[n - 1].t - frames[0].t) * 1000) : 0;
  return { frames: n, durationMs: ms, fps: ms > 0 && n > 1 ? (n - 1) / (ms / 1000) : 0,
    validFrameRatio: n ? frames.filter(f => f.valid).length / n : 0, poseRatio: n ? frames.filter(f => f.hasPose).length / n : 0 };
}

/** Primer motivo para repetir la toma, o null. Mismas reglas que valida el servidor. */
export function problem(m, rules) {
  if (!m.frames) return 'hands';
  if (m.durationMs < rules.minDurationMs) return 'short';
  if (m.durationMs > rules.maxDurationMs) return 'long';
  if (m.fps < rules.minFps) return 'fps';
  if (m.validFrameRatio < rules.minValidFrameRatio) return m.poseRatio < rules.minValidFrameRatio ? 'body' : 'hands';
  return null;
}

/** Hasta 6 decimales; "0.0" para los ausentes, igual que la tesis y las apps. */
export function num(v) {
  if (!Number.isFinite(v) || v === 0) return '0.0';
  const s = v.toFixed(6).replace(/(\.\d*?)0+$/, '$1');
  return s === '-0.' || s === '0.' ? '0.0' : s.endsWith('.') ? s + '0' : s;
}

/** CSV de la tesis: sin encabezado, 230 columnas (toma, palabra, cuadro, ms, RH63 | LH63 | POSE100). */
export function toCsv(frames, take, classification) {
  const t0 = frames[0]?.t ?? 0;
  return frames.map((f, i) => {
    const c = [...f.v.subarray(RIGHT, RIGHT + HAND), ...f.v.subarray(LEFT, LEFT + HAND), ...f.v.subarray(POSE, POSE + 100)];
    return [take, classification, i, num(Math.round((f.t - t0) * 10000) / 10), ...c.map(num)].join(',');
  }).join('\n') + '\n';
}

/** Inverso de `toCsv` (el panel lo usa para ver la animación de una toma). */
export function fromCsv(text) {
  return text.split(/\r?\n/).filter(Boolean).map(l => {
    const c = l.split(',').map(Number), v = new Float32Array(VALUES);
    v.set(c.slice(4 + 126), POSE); v.set(c.slice(4 + 63, 4 + 126), LEFT); v.set(c.slice(4, 4 + 63), RIGHT);
    return { t: c[3] / 1000, v, valid: v.subarray(0, 100).some(Boolean) && v.subarray(100).some(Boolean) };
  });
}

const POSE_EDGES = [[11, 12], [11, 13], [13, 15], [12, 14], [14, 16], [11, 23], [12, 24], [23, 24], [0, 2], [2, 7], [0, 5], [5, 8], [9, 10]];
const HAND_EDGES = [[0, 1], [1, 2], [2, 3], [3, 4], [0, 5], [5, 6], [6, 7], [7, 8], [5, 9], [9, 10], [10, 11], [11, 12], [9, 13], [13, 14], [14, 15], [15, 16], [13, 17], [17, 18], [18, 19], [19, 20], [0, 17]];

/** Repite en bucle la figura de puntos en un <canvas>. Devuelve la función para detenerla. */
export function replay(canvas, frames, { aspect = 9 / 16 } = {}) {
  const W = canvas.width = 480, H = canvas.height = Math.round(W * aspect), g = canvas.getContext('2d');
  const t0 = frames[0]?.t ?? 0, total = (frames.at(-1)?.t ?? 0) - t0, start = performance.now();
  let on = true;
  const lines = (v, edges, at, step, color, width) => {
    g.strokeStyle = color; g.lineWidth = width; g.lineCap = 'round'; g.beginPath();
    for (const [a, b] of edges) {
      const ax = v[at + a * step], ay = v[at + a * step + 1], bx = v[at + b * step], by = v[at + b * step + 1];
      if (!(ax || ay) || !(bx || by)) continue;
      g.moveTo(ax * W, ay * H); g.lineTo(bx * W, by * H);
    }
    g.stroke();
  };
  const draw = now => {
    if (!on) return;
    const t = ((now - start) / 1000) % (total + 0.5);
    let i = 0; while (i + 1 < frames.length && frames[i + 1].t - t0 <= t) i++;
    g.clearRect(0, 0, W, H);
    const f = frames[i];
    if (f) {
      lines(f.v, POSE_EDGES, POSE, 4, f.valid ? '#34C759' : '#8a8a8e', 4);
      lines(f.v, HAND_EDGES, LEFT, 3, '#fff', 2.5); lines(f.v, HAND_EDGES, RIGHT, 3, '#fff', 2.5);
    }
    requestAnimationFrame(draw);
  };
  requestAnimationFrame(draw);
  return () => { on = false; };
}
