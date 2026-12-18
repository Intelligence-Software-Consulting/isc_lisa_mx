#!/usr/bin/env bash
# Prepara los modelos privados que la app empaqueta (no se versionan en Git).
#   1. Exporta los pesos de la LSTM 64-128 v46 desde el .h5 (verifica el SHA-256 del contrato)
#      y, si existe, el modelo experimental v2 (ml/experimental/v2normaug_ep20.h5).
#   2. Descarga holistic_landmarker.task de MediaPipe (modelo oficial de Google).
# Uso:  bash ml/scripts/setup_models.sh [ruta al .h5]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
H5="${1:-$HOME/PhD/LSM_DATA_04_MODEL_VERSIONS/v46/LSTM_64_128/LSTM_64_128.h5}"
OUT="$ROOT/ios/App/Model"
mkdir -p "$OUT"

python3 -m pip show h5py >/dev/null 2>&1 || python3 -m pip install --user h5py numpy
python3 "$ROOT/ml/scripts/export_weights.py" "$H5" "$OUT"
# Modelo re-entrenado experimental (16-dic-2026), si está en ml/experimental.
V2="$ROOT/ml/experimental/v2normaug_ep20.h5"
if [ -s "$V2" ]; then python3 "$ROOT/ml/scripts/export_weights.py" "$V2" "$OUT"; fi

TASK_URL="https://huggingface.co/litert-community/MediaPipe-HolisticLandmarker/resolve/main/holistic_landmarker.task"
if [ ! -s "$OUT/holistic_landmarker.task" ]; then
  echo "Descargando holistic_landmarker.task…"
  curl -fL "$TASK_URL" -o "$OUT/holistic_landmarker.task"
fi
shasum -a 256 "$OUT"/*
echo "Listo. Ahora: cd ios && xcodegen generate"
