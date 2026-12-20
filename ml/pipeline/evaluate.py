#!/usr/bin/env python3
"""Evaluación con la misma lógica de decisión que la app.

1) Historias (LSM_DATA_07_VIDEOS_CASES): 16 videos de oraciones de salud. 6 son del signante
   del entrenamiento (S-BASE0) y 10 de otros 4 signantes (SUJETO_1..4) que NUNCA se usan para
   entrenar: es la prueba "dejando signantes fuera" disponible hoy. Métrica: palabras de la historia
   reconocidas en orden (LCS) / palabras de la historia; precisión = aciertos / palabras emitidas.
2) Clips de signantes reservados (cuando existan en la nube): exactitud por ventana y por clip
   (voto de las ventanas) sobre signantes que no entraron al entrenamiento.

Uso:  python ml/pipeline/evaluate.py MODELO.h5 [--eval-kp ml/_data/eval_kp] [--show]
"""
import argparse
import json
import os
import sys
from collections import Counter
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts" / "retrain"))
sys.path.insert(0, str(Path(__file__).resolve().parent))
from norm import normalize_v2  # noqa: E402  (fuente única de la normalización; la app la replica)
from dataset import LABELS, WIN, valid_mask  # noqa: E402

UP = [l.upper() for l in LABELS]
STORIES = {0: "AYER LUNES YO BEBER FRIO HOY YO CANSADO", 1: "HOY PERRO YO PELEAR YO BRAZO DOLOR AMBULANCIA RAPIDO",
           2: "AHORA YO MAL MAREO DOLOR HOSPITAL IR DOCTOR", 3: "HOY CAMARON COMER YO MAL EMERGENCIA",
           4: "HOY ESPOSA CONVULCIONES AMBULANCIA RAPIDO", 5: "HOY TRABAJO YO MANO INFECCION DOCTOR VER RAPIDO"}


def preprocess(W, preprocessing):
    return normalize_v2(W) if preprocessing == "window_norm_v2" else W


def stream_windows(k):
    """Ventanas como en la app: cola de cuadros admitidos (pose + mano), una inferencia cada 2 cuadros."""
    seq, W = [], []
    for fc, x in enumerate(k, 1):
        if x[:100].any() and x[100:].any():
            seq.append(x); seq = seq[-WIN:]
        if fc % 2 == 0 and len(seq) == WIN:
            W.append(np.array(seq))
    return np.array(W, np.float32).reshape(-1, WIN, 226)


def decide(P, thr, vote=10):
    toks, hist = [], []
    for p in P:
        a = int(np.argmax(p)); hist.append(a); hist = hist[-vote:]
        mode = max(set(hist), key=hist.count)
        if len(hist) >= 3 and mode == a and p[a] > thr and (not toks or toks[-1] != UP[a]):
            toks.append(UP[a])
    return toks


def lcs(a, b):
    d = [[0] * (len(b) + 1) for _ in range(len(a) + 1)]
    for i in range(len(a)):
        for j in range(len(b)):
            d[i + 1][j + 1] = d[i][j] + 1 if a[i] == b[j] else max(d[i][j + 1], d[i + 1][j])
    return d[-1][-1]


def story_eval(predict, eval_kp, preprocessing, thrs=(0.8, 0.9)):
    files = sorted(Path(eval_kp).glob("CASO_*.npy"))
    if not files:
        return None
    probs = {}
    for f in files:
        W = stream_windows(np.load(f))
        probs[f.stem] = predict(preprocess(W, preprocessing)) if len(W) else np.zeros((0, len(LABELS)))
    out = {}
    for thr in thrs:
        agg = {"base": [0, 0, 0], "otros": [0, 0, 0]}
        rows = []
        for name, P in probs.items():
            c = int(name.split("_")[1])
            story = [w for w in STORIES[c].split() if w in UP]
            t = decide(P, thr); m = lcs(t, story)
            g = agg["otros" if "SUJETO" in name else "base"]
            g[0] += m; g[1] += len(story); g[2] += len(t)
            rows.append({"video": name, "aciertos": m, "palabras": len(story), "emitidas": t})
        out[str(thr)] = {k: {"aciertos": v[0], "palabras": v[1], "emitidas": v[2],
                             "recall": v[0] / max(v[1], 1), "precision": v[0] / max(v[2], 1)} for k, v in agg.items()}
        out[str(thr)]["videos"] = rows
    return out


def clip_eval(predict, clips, preprocessing):
    """clips: lista de (label, signer, frames). Exactitud por ventana y por clip (voto)."""
    win_ok = win_n = clip_ok = 0
    per_signer = {}
    for label, signer, k in clips:
        v = k[valid_mask(k)]
        if len(v) < WIN:
            continue
        W = np.stack([v[i:i + WIN] for i in range(0, len(v) - WIN + 1, 2)])
        p = predict(preprocess(W, preprocessing)).argmax(1)
        target = LABELS.index(label)
        win_ok += int((p == target).sum()); win_n += len(p)
        ok = Counter(p.tolist()).most_common(1)[0][0] == target
        clip_ok += ok
        s = per_signer.setdefault(signer, [0, 0]); s[0] += ok; s[1] += 1
    n = sum(v[1] for v in per_signer.values())
    if not n:
        return None
    return {"clips": n, "exactitud_clip": clip_ok / n, "exactitud_ventana": win_ok / max(win_n, 1),
            "por_signante": {s: {"aciertos": a, "clips": b} for s, (a, b) in per_signer.items()}}


def keras_predictor(model):
    return lambda W: model.predict(W, batch_size=512, verbose=0)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("model")
    ap.add_argument("--eval-kp", default=str(Path(__file__).resolve().parents[1] / "_data" / "eval_kp"))
    ap.add_argument("--preprocessing", default=None, help="window_norm_v2 | none (por defecto: del .meta.json o v2)")
    ap.add_argument("--show", action="store_true")
    a = ap.parse_args()
    from tfsetup import tf as _tf
    tf = _tf()
    meta = Path(a.model).with_suffix(".meta.json")
    prep = a.preprocessing or (json.loads(meta.read_text())["preprocessing"] if meta.exists() else "window_norm_v2")
    m = tf.keras.models.load_model(a.model, compile=False)
    r = story_eval(keras_predictor(m), a.eval_kp, prep)
    for thr in ("0.8", "0.9"):
        b, o = r[thr]["base"], r[thr]["otros"]
        print(f"umbral {thr}: signante base {b['aciertos']}/{b['palabras']} | otros signantes "
              f"{o['aciertos']}/{o['palabras']} ({o['recall']:.0%}), precisión {o['precision']:.2f}")
        if a.show:
            for v in r[thr]["videos"]:
                print(f"   {v['video']:45s} {v['aciertos']}/{v['palabras']}  {' '.join(v['emitidas'])}")


if __name__ == "__main__":
    main()
