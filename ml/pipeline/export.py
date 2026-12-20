#!/usr/bin/env python3
"""Exporta un modelo entrenado por el pipeline al formato del motor nativo y comprueba paridad.

1. Pesos: ml/scripts/export_weights.py -> lstm_64_128_v2norm.weights.{bin,json} (nombre que la app
   carga para el modelo predeterminado; preprocessing "window_norm_v2").
2. Paridad del archivo exportado: se leen los float32 del .bin con el manifiesto (sin Keras) y un paso
   hacia adelante en NumPy (misma matemática que NativeLSTMEngine) debe reproducir a Keras en ventanas
   reales de prueba: |Δp| máx < 1e-4.
3. Accesorio para Swift: las mismas 7 ventanas crudas de ml/fixtures/v2norm_parity.json con las
   probabilidades del modelo nuevo (WindowNormalizationTests.testRetrainedModelEndToEndMatchesKeras).

Con --promote copia los pesos a ios/App/Model y el accesorio a ml/fixtures/ (ambos fuera de Git o
revisables con git diff). Sin --promote todo queda en la carpeta del candidato.

Uso:  python ml/pipeline/export.py CANDIDATO.h5 [--promote]
"""
import argparse
import json
import shutil
import sys
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "ml" / "scripts"))
sys.path.insert(0, str(ROOT / "ml" / "scripts" / "retrain"))
sys.path.insert(0, str(HERE))
import export_weights  # noqa: E402
from norm import normalize_v2  # noqa: E402
from evaluate import stream_windows  # noqa: E402

OUT_NAME = "lstm_64_128_v2norm"
FIXTURE = ROOT / "ml" / "fixtures" / "v2norm_parity.json"


def numpy_forward_batch(w, X):
    """Paso hacia adelante en NumPy (float64), por lotes, con la matemática de NativeLSTMEngine
    (BN con epsilon 0.001, compuertas Keras i,f,c,o, ReLU, softmax). Equivale a
    make_parity_fixture.numpy_forward, vectorizado."""
    w = {k: v.astype(np.float64) for k, v in w.items()}
    h = (X - w["bn.moving_mean"]) / np.sqrt(w["bn.moving_variance"] + 1e-3) * w["bn.gamma"] + w["bn.beta"]
    sig = lambda z: 1 / (1 + np.exp(-z))

    def lstm(seq, k, r, b, units, return_seq):
        n = seq.shape[0]
        hs, cs, out = np.zeros((n, units)), np.zeros((n, units)), []
        for t in range(seq.shape[1]):
            z = seq[:, t] @ k + hs @ r + b
            i, f, c, o = (z[:, j * units:(j + 1) * units] for j in range(4))
            cs = sig(f) * cs + sig(i) * np.tanh(c)
            hs = sig(o) * np.tanh(cs)
            out.append(hs)
        return np.stack(out, 1) if return_seq else hs

    s1 = lstm(h, w["lstm1.kernel"], w["lstm1.recurrent"], w["lstm1.bias"], 64, True)
    s2 = lstm(s1, w["lstm2.kernel"], w["lstm2.recurrent"], w["lstm2.bias"], 128, False)
    d1 = np.maximum(0, s2 @ w["dense1.kernel"] + w["dense1.bias"])
    d2 = np.maximum(0, d1 @ w["dense2.kernel"] + w["dense2.bias"])
    z = d2 @ w["dense3.kernel"] + w["dense3.bias"]
    e = np.exp(z - z.max(1, keepdims=True))
    return e / e.sum(1, keepdims=True)


def load_bin(json_path):
    meta = json.loads(Path(json_path).read_text())
    flat = np.frombuffer(Path(json_path).with_name(Path(json_path).name.replace(".json", ".bin")).read_bytes(), "<f4")
    return meta, {t["name"]: flat[t["offset"]:t["offset"] + t["count"]].reshape(t["shape"]) for t in meta["tensors"]}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("model")
    ap.add_argument("--promote", action="store_true")
    ap.add_argument("--eval-kp", default=str(ROOT / "ml" / "_data" / "eval_kp"))
    a = ap.parse_args()
    from tfsetup import tf as _tf
    tf = _tf()

    h5 = Path(a.model)
    meta = json.loads(h5.with_suffix(".meta.json").read_text())
    out = h5.parent / "export"
    wmeta = export_weights.main(str(h5), str(out), model_id=meta["model_id"], out_name=OUT_NAME,
                                preprocessing=meta["preprocessing"])
    _, w = load_bin(out / f"{OUT_NAME}.weights.json")

    model = tf.keras.models.load_model(h5, compile=False)
    W = np.concatenate([stream_windows(np.load(f))[::10] for f in sorted(Path(a.eval_kp).glob("CASO_*.npy"))])
    fx = json.loads(FIXTURE.read_text())
    raws = np.array([c["raw"] for c in fx["cases"]], np.float32).reshape(-1, 30, 226)
    batch = normalize_v2(np.concatenate([raws, W]))
    keras_p = model.predict(batch, batch_size=512, verbose=0)
    np_p = numpy_forward_batch(w, batch.astype(np.float64))
    diff = float(np.abs(np_p - keras_p).max())
    agree = float((np_p.argmax(1) == keras_p.argmax(1)).mean())
    ok = diff < 1e-4 and agree == 1.0
    print(f"Paridad .bin (NumPy) vs Keras en {len(batch)} ventanas: |Δp| máx {diff:.2e}, misma clase {agree:.1%} -> {'OK' if ok else 'FALLA'}")

    new_fx = {"aspect": fx["aspect"], "model_id": meta["model_id"], "weights_sha256": wmeta["weights_sha256"],
              "cases": [{"raw": c["raw"], "normalized": c["normalized"], "probabilities": [float(v) for v in p]}
                        for c, p in zip(fx["cases"], keras_p[:len(raws)])]}
    (out / "v2norm_parity.json").write_text(json.dumps(new_fx))
    report = {"model_id": meta["model_id"], "weights_sha256": wmeta["weights_sha256"], "parity_max_abs_diff": diff,
              "parity_class_agreement": agree, "parity_windows": int(len(batch)), "parity_ok": ok}
    (out / "parity.json").write_text(json.dumps(report, indent=1))
    if not ok:
        sys.exit("Paridad fallida: no se promueve.")
    if a.promote:
        dst = ROOT / "ios" / "App" / "Model"
        dst.mkdir(parents=True, exist_ok=True)
        for ext in ("bin", "json"):
            shutil.copy2(out / f"{OUT_NAME}.weights.{ext}", dst / f"{OUT_NAME}.weights.{ext}")
        shutil.copy2(out / "v2norm_parity.json", FIXTURE)
        print(f"Promovido: {dst}/{OUT_NAME}.weights.* y {FIXTURE.relative_to(ROOT)}. "
              "Siguiente: correr las pruebas de LisaCore (WindowNormalizationTests) y compilar la app.")


if __name__ == "__main__":
    main()
