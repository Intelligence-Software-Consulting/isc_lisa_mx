# De la toma al modelo: pipeline on-premise

> Actualizado 20 dic 2026: la app ya no sube video, solo el CSV de puntos.
> 23 dic 2026: también llegan tomas de la web (`contribuir.html`), con el mismo CSV y la misma ruta. Decisión de ISC: los 150 videos de S-BASE0 se quedan como base; todo lo nuevo son archivos de puntos, nunca video.
> 18 dic 2026: **Construido** en `ml/pipeline/`. Probado de punta a punta con la carga inicial S-BASE0.

## Idea

- **La nube es respaldo y punto de entrada.** La app sube cada toma como un **CSV de puntos** (formato de la tesis, sin video) a Azure Blob Storage
  (`stlisamx`, contenedor `lisa-contrib`, México Central), organizado por palabra y signante. El panel `/admin/` muestra cuánto crece.
- **El paso de clip a dato ocurre en un equipo local de ISC.** Ahí se descargan los clips nuevos, se procesan, se entrena
  y se producen nuevas versiones del modelo con más signantes y más diversidad.
- **Se parte de la base actual**: el video original de cada una de las 150 palabras (S-BASE0, ya en la nube) y la configuración de la tesis.
  **No se generan videos sintéticos** (ver `evaluations/sinteticos_por_toma_2026-12-18.md`): el aumento se hace en línea sobre los puntos.

## Entorno

Conda `tensorflow` del equipo (Python 3.8, TensorFlow 2.13, mediapipe 0.9.2.1, la versión con que se entrenó la tesis) y `az login`.
Entrena en CPU (el complemento Metal de TF 2.13 se cae con estas LSTM); en un M4 Max, 4,000 pasos tardan unos 4 minutos.

```bash
conda activate tensorflow
python ml/pipeline/run.py                 # sync -> extracción -> entrenamiento -> evaluación -> exportación (sin promover)
python ml/pipeline/export.py ml/_data/models/<versión>/final.h5 --promote   # tras revisar reporte.md
```

Datos fuera de Git en `ml/_data/` (o `LISA_DATA_DIR`): `raw/` videos de la nube, `keypoints/` secuencias, `models/<versión>/` modelos y reportes.

## Flujo

1. **Descarga incremental** (`sync_azure.py`, solo lectura). Lista `vocabulario/` y baja lo nuevo o cambiado (por ETag) con 8 descargas en paralelo.
   La segunda corrida sin cambios tarda unos 3 s. **Revocaciones:** si un blob ya no está en la nube (el signante lo borró o retiró su consentimiento),
   se borran su CSV (o video antiguo), sus puntos y su secuencia locales. Por cada CSV se escribe `{id}.meta.json` con la proporción de imagen, FPS y cámara de la tabla `Clips`. Si la tabla `Clips` es legible, se omiten tomas no `accepted`
   (la API la crea sola la primera vez que se usa; si no se puede leer, manda la presencia del blob). Ahí se reflejan las tomas que ISC rechaza en `/admin`. Revisión humana local: rutas en `ml/_data/revision/rechazados.txt`.
2. **Extracción** (`extract.py`). **CSV de la app:** solo se reordena de RH | LH | POSE (columnas de la tesis) a POSE | LH | RH; los puntos vienen del mismo MediaPipe que la app usa para reconocer, así que entrenamiento e inferencia ven la misma distribución. **Video antiguo y S-BASE0:** MediaPipe Holistic 0.9.2.1 con los parámetros del contrato (detección 0.85, seguimiento 0.25, complejidad 0):
   226 valores por cuadro, POSE100 | LH63 | RH63. Se guarda el clip completo `(T, 226)` y un `.json` con FPS, proporción, cuadros válidos y SHA-256 del video
   (no se repite si el archivo no cambió). Ojo: la base S-BASE0 se extrae con Holistic 0.9.2.1 y las tomas de la app con MediaPipe Tasks; la paridad entre ambos sigue sin medirse (ParityView + compare_parity.py). Las tomas de la web usan MediaPipe Tasks 1.5.0 con el mismo `holistic_landmarker.task` que las apps; en una imagen de prueba, el navegador (CPU) y Tasks en Python difieren como máximo 0.003 en x,y. Cada `.json` de puntos lleva `capture_source` (web, ios, android) y `device` para poder separar o excluir un origen.
   Comprobado: con complejidad 0 se reproduce mejor la secuencia de la tesis que con 1 o 2.
3. **Datos de entrenamiento** (`dataset.py`). Por palabra y signante, cada toma entra completa; en cada lote se recorta una ventana de 30 cuadros válidos
   (pose + al menos una mano, la misma regla de la app). Muestreo **balanceado**: palabra al azar → signante al azar → toma al azar.
   Clips verticales se llevan a la proporción de referencia antes de normalizar (equivale a lo que hace la app con `imageAspect`).
4. **Entrenamiento** (`train.py`). Misma arquitectura que el motor nativo (BN → LSTM 64 → LSTM 128 → Dense 64 → 32 → 150), normalización v2
   (`ml/scripts/retrain/norm.py`, la que replica la app) y aumento nuevo en cada época: escala, rotación ±6°, desplazamiento, velocidad 0.8–1.25×,
   espejo 30 %, ruido y caída de una mano. 4,000 pasos, escalados con √(signantes).
5. **Evaluación** (`evaluate.py`), siempre con personas fuera del entrenamiento:
   - las historias de SUJETO_1..4 (`LSM_DATA_07_VIDEOS_CASES`), con la lógica de decisión de la app;
   - cuando haya 3 o más signantes de la comunidad, se reserva el 20 % (de forma determinista por código) y se mide exactitud por clip y por ventana.
   Se compara contra el modelo vigente de la app. Luego el modelo **final** se re-entrena con todos los signantes.
6. **Publicación** (`export.py`). Pesos `lstm_64_128_v2norm.weights.{bin,json}` (el nombre que carga la app) y **paridad**: los float32 del `.bin`
   pasados por un paso hacia adelante en NumPy deben reproducir a Keras (|Δp| < 1e-4, misma clase en el 100 % de ~300 ventanas reales).
   Con `--promote` copia los pesos a `ios/App/Model` y actualiza `ml/fixtures/v2norm_parity.json` para la prueba de Swift
   (`WindowNormalizationTests.testRetrainedModelEndToEndMatchesKeras`). Configuración → Acerca de muestra el `model_id` del manifiesto empaquetado.

## Pendiente de decidir

- Frecuencia de reentrenamiento (por meta de signantes o por calendario).
- Dónde se guardan los respaldos de `ml/_data/` (secuencias y modelos).
- Medir con GPU y en teléfonos la diferencia de puntos entre web y app antes del primer reentrenamiento que mezcle orígenes.
