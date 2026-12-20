"""Entrenamiento de la LSTM 64-128 (misma arquitectura que corre el motor nativo de la app) con
normalización por ventana v2 y aumento de datos en espacio de puntos clave, nuevo en cada época.

La arquitectura y los nombres de capa deben coincidir con ml/scripts/export_weights.py (TENSORS):
BN -> LSTM 64 -> Dropout -> LSTM 128 -> Dropout -> Dense 64 relu -> Dropout -> Dense 32 relu -> Dense 150 softmax.
"""
import json
import os
import sys
import time
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts" / "retrain"))
from norm import normalize, augment, v2_from_norm  # noqa: E402
sys.path.insert(0, str(Path(__file__).resolve().parent))
from tfsetup import tf as _tf  # noqa: E402

PREPROCESSING = "window_norm_v2"
DEFAULTS = dict(steps=4000, batch=128, steps_per_epoch=200, lr=1e-3, lr_low=3e-4, lr_drop_at=0.7, dropout=0.2, seed=0)


def build_model(n_classes=150, dropout=0.2):
    tf = _tf()
    tf.keras.backend.clear_session()  # nombres de capa: lstm, lstm_1, dense, dense_1, dense_2 (export_weights.py)
    L = tf.keras.layers
    m = tf.keras.Sequential([
        L.Input((30, 226)), L.BatchNormalization(),
        L.LSTM(64, return_sequences=True), L.Dropout(dropout), L.LSTM(128), L.Dropout(dropout),
        L.Dense(64, activation="relu"), L.Dropout(dropout), L.Dense(32, activation="relu"),
        L.Dense(n_classes, activation="softmax")])
    m.compile(tf.keras.optimizers.Adam(DEFAULTS["lr"]), "sparse_categorical_crossentropy", metrics=["accuracy"])
    return m


def prepare(X, rng=None, aug=True):
    """Crudo de MediaPipe -> normalizado (v1) -> aumento opcional -> v2 (forma de mano)."""
    Xn = normalize(X)
    if aug:
        Xn = augment(Xn, rng)
    return v2_from_norm(Xn)


def train(pool, out_path=None, log=print, **kw):
    tf = _tf()
    cfg = {**DEFAULTS, **kw}
    tf.random.set_seed(cfg["seed"])
    rng = np.random.default_rng(cfg["seed"])
    m = build_model(dropout=cfg["dropout"])
    epochs = max(1, cfg["steps"] // cfg["steps_per_epoch"])
    t0 = time.time()
    for ep in range(epochs):
        if ep == int(epochs * cfg["lr_drop_at"]):
            m.optimizer.learning_rate.assign(cfg["lr_low"])
        X, y = pool.sample(cfg["steps_per_epoch"] * cfg["batch"], rng)
        h = m.fit(prepare(X, rng), y, batch_size=cfg["batch"], epochs=1, verbose=0)
        if ep % 5 == 0 or ep == epochs - 1:
            log(f"  época {ep + 1}/{epochs} pérdida {h.history['loss'][-1]:.3f} exactitud(aum.) {h.history['accuracy'][-1]:.3f} "
                f"{time.time() - t0:.0f}s")
    if out_path:
        out_path = Path(out_path)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        m.save(out_path)
        meta = {"preprocessing": PREPROCESSING, "architecture": "BN-LSTM64-LSTM128-D64-D32-D150", "config": cfg,
                "signers": pool.signers(), "data": pool.summary(), "tensorflow": tf.__version__,
                "seconds": round(time.time() - t0)}
        out_path.with_suffix(".meta.json").write_text(json.dumps(meta, indent=1, ensure_ascii=False))
    return m
