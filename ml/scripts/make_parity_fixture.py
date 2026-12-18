#!/usr/bin/env python3
"""Genera ml/fixtures/v46_parity.json: entradas reales (30x226) y probabilidades de Keras 2.13
para comprobar, valor por valor, que el motor nativo de iOS reproduce el modelo.

Requiere TensorFlow 2.13 (el mismo marco con que se entrenó):
    python3 ml/scripts/make_parity_fixture.py MODEL.h5 ml/fixtures/v46_sequences_raw.json ml/fixtures/v46_parity.json

Además de las secuencias reales agrega casos borde: ventana en ceros, solo pose
(manos en cero) y una secuencia real invertida (newest_first) para documentar el efecto del orden.
"""
import json
import sys

import numpy as np
import tensorflow as tf


def numpy_forward(w, x):
    """Paso hacia adelante independiente de Keras, para documentar la matemática exacta."""
    eps = 1e-3
    h = (x - w["bn.moving_mean"]) / np.sqrt(w["bn.moving_variance"] + eps) * w["bn.gamma"] + w["bn.beta"]

    def lstm(seq, k, r, b, units, return_seq):
        hs, cs, out = np.zeros(units, np.float32), np.zeros(units, np.float32), []
        sig = lambda z: 1 / (1 + np.exp(-z))
        for t in range(seq.shape[0]):
            z = seq[t] @ k + hs @ r + b
            i, f, c, o = (z[j * units:(j + 1) * units] for j in range(4))
            cs = sig(f) * cs + sig(i) * np.tanh(c)
            hs = sig(o) * np.tanh(cs)
            out.append(hs)
        return np.stack(out) if return_seq else hs

    s1 = lstm(h, w["lstm1.kernel"], w["lstm1.recurrent"], w["lstm1.bias"], 64, True)
    s2 = lstm(s1, w["lstm2.kernel"], w["lstm2.recurrent"], w["lstm2.bias"], 128, False)
    d1 = np.maximum(0, s2 @ w["dense1.kernel"] + w["dense1.bias"])
    d2 = np.maximum(0, d1 @ w["dense2.kernel"] + w["dense2.bias"])
    z = d2 @ w["dense3.kernel"] + w["dense3.bias"]
    e = np.exp(z - z.max())
    return e / e.sum()


def main(h5, raw_path, out_path):
    model = tf.keras.models.load_model(h5, compile=False)
    names = ["bn.gamma", "bn.beta", "bn.moving_mean", "bn.moving_variance"]
    bn = model.layers[0].get_weights()
    w = dict(zip(names, bn))
    for prefix, layer in (("lstm1", 1), ("lstm2", 3)):
        k, r, b = model.layers[layer].get_weights()
        w.update({f"{prefix}.kernel": k, f"{prefix}.recurrent": r, f"{prefix}.bias": b})
    for prefix, layer in (("dense1", 5), ("dense2", 7), ("dense3", 8)):
        k, b = model.layers[layer].get_weights()
        w.update({f"{prefix}.kernel": k, f"{prefix}.bias": b})

    raw = json.load(open(raw_path))["sequences"]
    cases = [{"name": f"{s['label']} ({s['source']})", "expected_class": s["class_index"],
              "input": np.asarray(s["frames"], np.float32)} for s in raw]
    zeros = np.zeros((30, 226), np.float32)
    pose_only = cases[2]["input"].copy(); pose_only[:, 100:] = 0
    cases += [
        {"name": "ventana en ceros", "expected_class": None, "input": zeros},
        {"name": "solo pose, manos en cero (no admisible en la app)", "expected_class": None, "input": pose_only},
        {"name": f"{raw[2]['label']} invertida (newest_first, orden del cuaderno)", "expected_class": None,
         "input": cases[2]["input"][::-1].copy()},
    ]

    batch = np.stack([c["input"] for c in cases])
    keras_probs = model.predict(batch, verbose=0)
    out = []
    max_np_diff = 0.0
    for c, p in zip(cases, keras_probs):
        np_p = numpy_forward(w, c["input"])
        max_np_diff = max(max_np_diff, float(np.abs(np_p - p).max()))
        top = np.argsort(-p)[:5]
        out.append({
            "name": c["name"],
            "expected_class": c["expected_class"],
            "keras_top5": [[int(i), float(p[i])] for i in top],
            "input": c["input"].round(9).tolist(),
            "keras_probabilities": [float(v) for v in p],
        })
        print(f"{c['name'][:60]:60s} top={top[0]:3d} p={p[top[0]]:.4f}")
    print(f"max |numpy - keras| = {max_np_diff:.2e}")
    json.dump({
        "description": "Paridad del motor: probabilidades de Keras 2.13 para entradas 30x226 (oldest_first).",
        "model_id": "msl150-v46-lstm-64-128",
        "source_h5_sha256": "0e10c09dd57f52615108b956a76623a721a85930e88f22b55754b1869ab9372f",
        "tensorflow": tf.__version__,
        "numpy_vs_keras_max_abs_diff": max_np_diff,
        "cases": out,
    }, open(out_path, "w"))


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    main(*sys.argv[1:])
