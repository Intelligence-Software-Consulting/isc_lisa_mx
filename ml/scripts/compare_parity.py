#!/usr/bin/env python3
"""Hito 4: compara los 226 valores que extrae el iPhone (modo «Prueba de paridad» de la app)
contra MediaPipe Holistic en Python sobre el MISMO video, y el efecto en el modelo.

    python3 ml/scripts/compare_parity.py IOS.json VIDEO.mp4 MODEL.h5 [--labels contracts/labels.v1.json]

Entorno sugerido (Python 3.11): tensorflow 2.13 (tensorflow-macos en Apple Silicon),
mediapipe 0.10.21, opencv-python, numpy<2.
La referencia del entrenamiento fue mediapipe 0.9.2.1, que ya no se distribuye; 0.10.21 con
solutions.holistic es la más cercana disponible (ver evaluations/model_comparison.md).

Escribe IOS_report.md junto al JSON y lo imprime.
"""
import argparse
import json
import os
from collections import Counter
from pathlib import Path

import numpy as np

os.environ.setdefault("TF_CPP_MIN_LOG_LEVEL", "3")

BLOCKS = {
    "pose xyz": np.r_[np.concatenate([np.arange(i * 4, i * 4 + 3) for i in range(25)])],
    "pose visibility": np.arange(3, 100, 4),
    "mano izquierda": np.arange(100, 163),
    "mano derecha": np.arange(163, 226),
}


def python_keypoints(video):
    import cv2
    import mediapipe as mp

    def kp(r):
        rh = np.array([[l.x, l.y, l.z] for l in r.right_hand_landmarks.landmark]).flatten() if r.right_hand_landmarks else np.zeros(63)
        lh = np.array([[l.x, l.y, l.z] for l in r.left_hand_landmarks.landmark]).flatten() if r.left_hand_landmarks else np.zeros(63)
        pose = np.array([[l.x, l.y, l.z, l.visibility] for i, l in enumerate(r.pose_landmarks.landmark) if i < 25]).flatten() if r.pose_landmarks else np.zeros(100)
        return np.concatenate([pose, lh, rh])

    cap, out = cv2.VideoCapture(str(video)), []
    with mp.solutions.holistic.Holistic(min_detection_confidence=0.85, min_tracking_confidence=0.25, model_complexity=0) as h:
        while True:
            ok, f = cap.read()
            if not ok:
                break
            img = cv2.cvtColor(f, cv2.COLOR_BGR2RGB)
            img.flags.writeable = False
            out.append(kp(h.process(img)))
    return np.asarray(out, np.float32), cap.get(cv2.CAP_PROP_FRAME_WIDTH), cap.get(cv2.CAP_PROP_FRAME_HEIGHT)


def presence(k):
    return {"pose": k[:, :100].any(1), "LH": k[:, 100:163].any(1), "RH": k[:, 163:].any(1)}


def windows(kps, stride=2):
    """Ventanas oldest_first con la regla de admisión del contrato (pose + ≥1 mano)."""
    seq, idx, since = [], [], 0
    for i, k in enumerate(kps):
        if not (k[:100].any() and k[100:].any()):
            continue
        seq.append(k); seq = seq[-30:]
        if len(seq) == 30:
            since += 1
            if since == 1 or since % stride == 1:
                idx.append(i); yield i, np.stack(seq)


def decide(probs, labels, thr=0.8, vote=10):
    recent, tokens = [], []
    for p in probs:
        top = int(p.argmax()); recent.append(top); recent = recent[-vote:]
        c = Counter(recent); best = max(c.values())
        mode = next(x for x in reversed(recent) if c[x] == best)
        if p[top] > thr and mode == top and (not tokens or tokens[-1] != labels[top]):
            tokens.append(labels[top])
    return tokens


def pct(a, q):
    return float(np.percentile(a, q)) if len(a) else float("nan")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("ios_json"); ap.add_argument("video"); ap.add_argument("model_h5")
    ap.add_argument("--labels", default=str(Path(__file__).resolve().parents[2] / "contracts/labels.v1.json"))
    a = ap.parse_args()

    ios = json.load(open(a.ios_json))
    k_ios = np.asarray(ios["frames"], np.float32)
    k_py, w, h = python_keypoints(a.video)
    n = min(len(k_ios), len(k_py))
    lines = [f"# Paridad de puntos: iPhone vs Python", "",
             f"- Video: `{Path(a.video).name}` ({int(w)}×{int(h)}); iPhone {ios.get('width')}×{ios.get('height')}",
             f"- Cuadros: iPhone {len(k_ios)}, Python {len(k_py)} (se comparan {n})",
             f"- Tiempo de proceso en iPhone: {ios.get('elapsedSeconds', 0):.1f} s", ""]
    k_ios, k_py = k_ios[:n], k_py[:n]

    pi, pp = presence(k_ios), presence(k_py)
    lines += ["## Presencia de bloques", "", "| Bloque | iPhone | Python | Coinciden |", "|---|---|---|---|"]
    for b in ("pose", "LH", "RH"):
        lines.append(f"| {b} | {pi[b].mean():.1%} | {pp[b].mean():.1%} | {(pi[b] == pp[b]).mean():.1%} |")
    swapped = ((pi["LH"] & ~pi["RH"] & pp["RH"] & ~pp["LH"]) | (pi["RH"] & ~pi["LH"] & pp["LH"] & ~pp["RH"])).sum()
    lines += ["", f"Cuadros con una sola mano y etiqueta izquierda/derecha cruzada: **{swapped}** (debería ser 0; si no, revisar espejo).", ""]

    lines += ["## Diferencia absoluta donde ambos detectan el bloque", "", "| Bloque | p50 | p95 | máx |", "|---|---|---|---|"]
    for name, cols in BLOCKS.items():
        key = "pose" if name.startswith("pose") else ("LH" if "izq" in name else "RH")
        both = pi[key] & pp[key]
        d = np.abs(k_ios[both][:, cols] - k_py[both][:, cols]).ravel()
        lines.append(f"| {name} | {pct(d, 50):.4f} | {pct(d, 95):.4f} | {d.max() if d.size else float('nan'):.4f} |")

    import tensorflow as tf
    labels = [l["id"] for l in json.load(open(a.labels))["labels"]]
    model = tf.keras.models.load_model(a.model_h5, compile=False)

    def run(k):
        ws = list(windows(k))
        if not ws:
            return [], np.zeros((0, 150))
        return [i for i, _ in ws], model.predict(np.stack([x for _, x in ws]), verbose=0)

    ii, prob_i = run(k_ios); ip, prob_p = run(k_py)
    common = sorted(set(ii) & set(ip))
    lines += ["", "## Efecto en el modelo (LSTM 64-128 v46)", ""]
    if common:
        pi_ = prob_i[[ii.index(c) for c in common]]; pp_ = prob_p[[ip.index(c) for c in common]]
        agree = (pi_.argmax(1) == pp_.argmax(1)).mean()
        lines += [f"- Ventanas en ambos: {len(common)} (iPhone {len(ii)}, Python {len(ip)})",
                  f"- Coincidencia de la clase más probable: **{agree:.1%}**",
                  f"- |Δp| máxima: {np.abs(pi_ - pp_).max():.4f}; p95: {np.percentile(np.abs(pi_ - pp_).max(1), 95):.4f}"]
    lines += [f"- Palabras aceptadas iPhone: {' · '.join(decide(prob_i, labels)) or '—'}",
              f"- Palabras aceptadas Python: {' · '.join(decide(prob_p, labels)) or '—'}", "",
              "Criterio provisional: presencia ≥ 95 % igual, 0 manos cruzadas, coincidencia de clase ≥ 90 %. "
              "Si no se cumple, no se declara paridad (contrato: parity_status = failed) y se documenta la distribución."]
    report = "\n".join(lines)
    out = Path(a.ios_json).with_name(Path(a.ios_json).stem + "_report.md")
    out.write_text(report)
    print(report)
    print(f"\nReporte: {out}")


if __name__ == "__main__":
    main()
