#!/usr/bin/env bash
# Copia los modelos privados (que ya usa iOS) a los assets de Android. No se versionan en Git.
#   ios/App/Model/lstm_64_128_v2norm.weights.{json,bin}   (predeterminado)
#   ios/App/Model/lstm_64_128_v46.weights.{json,bin}      (opcional, solo horizontal)
#   ios/App/Model/holistic_landmarker.task                (MediaPipe)
# Si faltan en iOS, primero: bash ml/scripts/setup_models.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SRC="$ROOT/ios/App/Model"
DST="$ROOT/android/app/src/main/assets/model"
mkdir -p "$DST"
for f in lstm_64_128_v2norm.weights.json lstm_64_128_v2norm.weights.bin \
         lstm_64_128_v46.weights.json lstm_64_128_v46.weights.bin holistic_landmarker.task; do
  if [ -s "$SRC/$f" ]; then cp "$SRC/$f" "$DST/$f"; echo "copiado  $f"; else echo "FALTA    $f"; fi
done
shasum -a 256 "$DST"/* 2>/dev/null || sha256sum "$DST"/*
echo "Listo. Comprueba con 'git status' que assets/model NO aparece."
