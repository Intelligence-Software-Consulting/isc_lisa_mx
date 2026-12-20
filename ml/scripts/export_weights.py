#!/usr/bin/env python3
"""Exporta los pesos de la LSTM 64-128 v46 (.h5 de Keras 2.13) a un binario float32
que lee el motor nativo de la app (LisaCore.NativeLSTMEngine).

Solo necesita h5py y numpy (no TensorFlow):
    python3 ml/scripts/export_weights.py \
        ~/PhD/LSM_DATA_04_MODEL_VERSIONS/v46/LSTM_64_128/LSTM_64_128.h5 \
        ios/App/Model

Escribe:
    lstm_64_128_v46.weights.bin   (float32 little-endian, concatenado)
    lstm_64_128_v46.weights.json  (manifiesto: tensores, formas, offsets y SHA-256)

Los pesos son privados: la carpeta ios/App/Model está en .gitignore.
"""
import hashlib
import json
import sys
from pathlib import Path

import h5py
import numpy as np

# Modelos conocidos: SHA-256 del .h5 -> (id, nombre de salida, preprocesamiento que espera).
KNOWN = {
    "0e10c09dd57f52615108b956a76623a721a85930e88f22b55754b1869ab9372f":
        ("msl150-v46-lstm-64-128", "lstm_64_128_v46", "none"),
    "6f3c55df7518cca9": ("msl150-v2normaug-ep20-lstm-64-128", "lstm_64_128_v2norm", "window_norm_v2"),  # prefijo
}

# (nombre en el manifiesto, ruta dentro de model_weights, forma esperada)
TENSORS = [
    ("bn.gamma",            "batch_normalization/batch_normalization/gamma:0",           (226,)),
    ("bn.beta",             "batch_normalization/batch_normalization/beta:0",            (226,)),
    ("bn.moving_mean",      "batch_normalization/batch_normalization/moving_mean:0",     (226,)),
    ("bn.moving_variance",  "batch_normalization/batch_normalization/moving_variance:0", (226,)),
    ("lstm1.kernel",        "lstm/lstm/lstm_cell/kernel:0",                (226, 256)),
    ("lstm1.recurrent",     "lstm/lstm/lstm_cell/recurrent_kernel:0",      (64, 256)),
    ("lstm1.bias",          "lstm/lstm/lstm_cell/bias:0",                  (256,)),
    ("lstm2.kernel",        "lstm_1/lstm_1/lstm_cell/kernel:0",            (64, 512)),
    ("lstm2.recurrent",     "lstm_1/lstm_1/lstm_cell/recurrent_kernel:0",  (128, 512)),
    ("lstm2.bias",          "lstm_1/lstm_1/lstm_cell/bias:0",              (512,)),
    ("dense1.kernel",       "dense/dense/kernel:0",     (128, 64)),
    ("dense1.bias",         "dense/dense/bias:0",       (64,)),
    ("dense2.kernel",       "dense_1/dense_1/kernel:0", (64, 32)),
    ("dense2.bias",         "dense_1/dense_1/bias:0",   (32,)),
    ("dense3.kernel",       "dense_2/dense_2/kernel:0", (32, 150)),
    ("dense3.bias",         "dense_2/dense_2/bias:0",   (150,)),
]


def find(group, suffix):
    """Busca un dataset por sufijo (los nombres de celda cambian entre versiones de Keras)."""
    hits = []
    group.visititems(lambda name, obj: hits.append(name) if isinstance(obj, h5py.Dataset) and name.endswith(suffix) else None)
    return hits


def main(h5_path: str, out_dir: str, model_id: str = None, out_name: str = None, preprocessing: str = None) -> dict:
    """Sin model_id solo acepta los .h5 de KNOWN. El pipeline on-premise (ml/pipeline/export.py) pasa
    model_id, out_name y preprocessing de modelos nuevos, registrados en su .meta.json."""
    h5_bytes = Path(h5_path).read_bytes()
    h5_sha = hashlib.sha256(h5_bytes).hexdigest()
    if model_id:
        if not (out_name and preprocessing):
            sys.exit("Con model_id hay que indicar también out_name y preprocessing.")
    else:
        match = [v for k, v in KNOWN.items() if h5_sha.startswith(k)]
        if not match:
            sys.exit(f"SHA-256 desconocido {h5_sha}; modelos aceptados: {list(KNOWN)}")
        model_id, out_name, preprocessing = match[0]

    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    chunks, manifest, offset = [], [], 0
    with h5py.File(h5_path, "r") as f:
        mw = f["model_weights"]
        for name, path, shape in TENSORS:
            layer, _, rest = path.partition("/")
            cands = [path] if path in mw else [f"{layer}/{h}" for h in find(mw[layer], rest.split("/")[-1])]
            if len(cands) != 1:
                sys.exit(f"No encontré un único tensor para {name}: {cands}")
            arr = np.asarray(mw[cands[0]], dtype=np.float32)
            if arr.shape != shape:
                sys.exit(f"{name}: forma {arr.shape}, se esperaba {shape}")
            flat = np.ascontiguousarray(arr).astype("<f4").ravel()  # fila mayor (C), como Keras
            chunks.append(flat.tobytes())
            manifest.append({"name": name, "shape": list(shape), "offset": offset, "count": int(flat.size)})
            offset += int(flat.size)

    blob = b"".join(chunks)
    (out / f"{out_name}.weights.bin").write_bytes(blob)
    meta = {
        "format": "lisa-weights-v1",
        "model_id": model_id,
        "preprocessing": preprocessing,
        "source_h5_sha256": h5_sha,
        "dtype": "float32-le",
        "layout": "row-major; Keras LSTM gates i,f,c,o; BatchNormalization epsilon 0.001",
        "bn_epsilon": 0.001,
        "total_floats": offset,
        "weights_sha256": hashlib.sha256(blob).hexdigest(),
        "tensors": manifest,
    }
    (out / f"{out_name}.weights.json").write_text(json.dumps(meta, indent=2))
    print(f"OK: {offset} floats ({len(blob)} bytes), sha256 {meta['weights_sha256']}")
    return meta


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
