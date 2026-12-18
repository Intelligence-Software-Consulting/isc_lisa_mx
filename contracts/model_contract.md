# LISA Mx: contrato del modelo (borrador 1.0.0-draft)

Auditoría de solo lectura de `/Users/armandobecerril/PhD`, hecha el 14 de diciembre de 2026. Cuando los artefactos locales y el README de MSL-150 no coinciden, mandan los artefactos locales. Archivos del contrato:

- `model_contract.v1.json`: la instancia que leerán iOS y Android.
- `model_contract.schema.json`: el JSON Schema 2020-12 con el que se valida la instancia.
- `labels.v1.json`: las 150 etiquetas en el orden de salida del modelo.

## 1. Modelo elegido

| Campo | Valor |
|---|---|
| Id | `msl150-v46-lstm-64-128` |
| Archivo | `LSM_DATA_04_MODEL_VERSIONS/v46/LSTM_64_128/LSTM_64_128.h5` |
| SHA-256 | `0e10c09dd57f52615108b956a76623a721a85930e88f22b55754b1869ab9372f` |
| Tamaño | 2,344,392 bytes y 189,502 parámetros, con fecha del 29 de noviembre de 2025 |
| Marco | TF 2.13 y Keras 2.13.1 en formato HDF5 |
| Arquitectura | BN → LSTM64(seq) → Drop0.2 → LSTM128 → Drop0.2 → Dense64 relu → Drop0.2 → Dense32 relu → Dense150 softmax |
| Entrenamiento | Adam con lr 0.0005, batch 64, 25 épocas, CCE y partición 80/20 estratificada (seed 42) |
| Métricas de señas aisladas (Exp. 2, v46) | precisión de prueba 0.9893, recall 0.9752, val_acc 0.9891 |
| Val. cruzada de 5 pliegues | exactitud 0.9915, precisión macro 0.9837, recall macro 0.9809 |
| Casos narrativos (MediaPipe 0.10.21) | SR de 56.8 a 63.6 % y KD de 84.1 a 93.2 %, según la configuración |

**Decisión (14 de diciembre de 2026).** Elegiste la LSTM 64–128 v46 después de comparar los dos modelos. Las razones:

- En uso continuo superó a la 128–128 en las 4 configuraciones probadas, por 2.3 a 13.6 puntos de SR.
- Pesa casi la mitad.
- Tiene validación cruzada.
- Es el modelo que el artículo usa para el sistema secuencial.

La comparación completa está en `../evaluations/model_comparison.md`.

**Alternativa documentada.** La `v46/LSTM_128_128.h5` (SHA-256 `6efbdd23…ec75`, 4.0 MB) es el modelo principal del artículo publicado ([Sensors 2026, 26(1), 27](https://www.mdpi.com/1424-8220/26/1/27)). Gana en señas aisladas, con precisión 0.9961 y recall 0.9916, pero su SR narrativo es de 47.7 a 56.8 %. Las cifras del artículo coinciden con `PERFORMANCE_LSM_MODELS_V46.csv`, así que la versión publicada es la **v46**. La tesis v3 de abril de 2026 usa en cambio las cifras de la v45.

**Trazabilidad de versiones:**

- Los `.h5` de `MSL-150/models/trained_models/` son idénticos por hash a los de **v45**. Por ejemplo, LSTM_64_128 tiene `b1951b9f…7e55` en ambos sitios.
- En cambio, `MSL-150/docs/performance/PERFORMANCE_LSM_MODELS.csv` reporta las métricas de **v46**. El repositorio público mezcla, por lo tanto, pesos v45 con métricas v46.
- El cuaderno `03_sequence_inference` carga los pesos v45 64–128. Con ellos se obtuvo el 45.45 % de SR que reporta el artículo.

## 2. ¿226 o 228 valores?

Son **226 valores por cuadro**. La cifra 228 no aparece en ningún artefacto local, ni en el código, los `.npy`, los `.h5`, la tesis o el artículo. Lo verifiqué así:

- Cada `.npy` tiene la cabecera `shape: (226,)`, `<f8`, tanto en v45 como en v46.
- La capa de entrada del `.h5` declara `batch_input_shape: [None, 30, 226]`.
- `extract_keypoints_lsm()` concatena 100 + 63 + 63.
- Las filas de los CSV de `LSM_DATA_02_TOTAL_CSV` tienen 230 columnas: 4 de metadatos (VIDEO_SAMPLE, CLASSIFICATION, FRAME, TIMESTAMP) más 226. De ahí viene el "30×230" que aparece en la tesis y en el artículo.

## 3. Vector por cuadro (orden exacto)

| Offset | Longitud | Bloque | Contenido |
|---|---|---|---|
| 0 | 100 | pose | landmarks 0–24 × (x, y, z, visibility). Se descartan 25–32 |
| 100 | 63 | left_hand | 21 × (x, y, z) de `left_hand_landmarks` |
| 163 | 63 | right_hand | 21 × (x, y, z) de `right_hand_landmarks` |

⚠️ **El README dice RH/LH/POSE, pero ese orden solo aplica a las columnas del CSV.** Lo que entra al modelo es **[POSE | LH | RH]**, porque así lo arman `extract_keypoints_lsm_from_csv` y `extract_keypoints_lsm`.

- **Normalización:** la app no hace ninguna. Las coordenadas van crudas, tal como las entrega MediaPipe, y la primera capa del modelo es BatchNormalization.
- **Puntos faltantes:** un bloque no detectado se rellena con ceros, igual que en el entrenamiento.

## 4. Secuencia y admisión de cuadros

- **Ventana:** 30 cuadros en orden **del más antiguo al más reciente**. Así se cargaron en el entrenamiento (`range(frames)`, de 0 a 29).
- **FPS:** el objetivo es 30. Los videos fuente se grabaron a 1080p y 30 FPS, y la aumentación de velocidad fue de ×0.85 a ×1.15. Por eso el contrato tolera unos ±4.5 FPS. Este margen es una inferencia mía y falta validarlo.
- **Admisión de cuadros:** solo se aceptan cuadros con pose **y** al menos una mano. `central_clean_data()` descartó en el entrenamiento las filas con 50 % o menos de columnas distintas de cero, así que un cuadro con solo pose nunca llegó al modelo. En una muestra de 4,380 cuadros encontré:
  - pose presente en el 100 %
  - mano derecha ausente en el 8.6 %
  - mano izquierda ausente en el 67 %
  - **ningún cuadro sin manos**
- **Paso de inferencia:** una inferencia cada 2 cuadros, unas 15 por segundo.
- 🔴 **Hallazgo:** el cuaderno de inferencia secuencial llena la ventana con `sequence.insert(0, kp)`, es decir, del más reciente al más antiguo. Es el orden inverso al del entrenamiento. El contrato fija `oldest_first`. Ya volví a medir los 6 casos con el orden corregido: el KD sube de forma consistente (de 82–88 % a 91–93 %) y el caso 0 llega al 100 %. El efecto en SR es mixto, con diferencias de 1 o 2 palabras sobre 44 (ver `../evaluations/model_comparison.md`).

## 5. Landmarker

| Parámetro | Valor de referencia |
|---|---|
| Implementación | mediapipe **0.9.2.1** con `solutions.holistic` (el README dice 0.10, pero el reporte de versiones dice 0.9.2.1) |
| min_detection_confidence | 0.85 |
| min_tracking_confidence | 0.25 |
| model_complexity | 0 |

En móvil corresponde usar MediaPipe Tasks `HolisticLandmarker`, que tiene [guía para iOS](https://developers.google.com/edge/mediapipe/solutions/vision/holistic_landmarker/ios). Tasks no expone `model_complexity`, así que la **paridad queda pendiente**. Hay que medirla con los videos de `LSM_DATA_07_VIDEOS_CASES` en el hito 4.

## 6. Cámara, espejo y encuadre

- **Espejo:** la imagen que recibe el modelo **no va espejada**, como la de una cámara normal que mira al señante. La vista previa sí puede espejarse para el usuario. Los datos son coherentes con un señante diestro grabado sin espejo:
  - `right_hand` está presente en el 90 % de los cuadros.
  - La muñeca de `right_hand` coincide con el landmark de pose 16, a una distancia mediana de 0.026.
  
  No hay metadato que lo confirme. Falta validarlo con un video grabado con la cámara frontal.
- **Proporción:** el entrenamiento fue en horizontal 16:9. Como x e y se normalizan sobre el ancho y el alto, una captura vertical deforma la escala. El cuaderno de inferencia además redimensionaba a 800×500 (16:10).
- **Encuadre de referencia** (percentiles p5/p50/p95 en v45), útil para la guía visual del hito 3:

| Punto | Valores |
|---|---|
| Nariz | x 0.47 / 0.51 / 0.55; y 0.27 / 0.29 / 0.33 |
| Hombros | y ≈ 0.47; ancho entre hombros 0.16 / 0.18 / 0.19 del ancho de la imagen |
| Caderas | y ≈ 0.96, en el borde inferior; visibilidad de cadera mediana de 0.83 |

## 7. Etiquetas

Hay 150 clases. El orden sale de `MSL-150/data/dictionary/terms.txt`, línea por línea con `.strip()`, y **no es alfabético**: el índice 0 es `hospital`, el 1 es `si` y el 149 es `pie`. Tres líneas traen espacios al final (`mal `, `mayo  `, `doctor `); `.strip()` los elimina. Las clases incompletas en v45 son `debil` (799 muestras), `garganta` (557) y `gripa` (367). La lista completa está en `labels.v1.json`.

## 8. Umbrales de decisión

Son los que usa `run_case_inference`:

- **Aceptación:** p > **0.8**, la clase debe ser la moda de las **10** últimas predicciones y coincidir con la predicción actual.
- **Registro:** se registra toda predicción con p > 0.5.
- **Repeticiones:** no se repite una palabra consecutiva.
- **Pantalla:** se muestran como máximo 5 palabras.

## 9. Pendientes antes de congelar la versión 1.0.0

1. ~~Confirmar el modelo~~: queda resuelto con la LSTM 64–128 v46.
2. Exportar a Core ML y a TFLite y registrar en `model.exported` el hash de cada archivo y la diferencia máxima de probabilidad frente al `.h5`.
3. Medir la paridad de landmarks entre Python 0.9.2.1 y Tasks Holistic.
4. Validar el espejo y el encuadre con un video propio grabado con el iPhone.
5. Volver a medir los casos narrativos con el orden `oldest_first`.
