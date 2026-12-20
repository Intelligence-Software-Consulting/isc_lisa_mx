# ¿Cuántos videos sintéticos por toma? (18 dic 2026)

**Resultado:** ninguno. Con aumento de datos en espacio de puntos clave durante el entrenamiento, agregar 10, 50 o 200 variantes sintéticas por video original **no mejora** el reconocimiento de signantes nuevos; en las tres semillas quedó **por debajo** de usar solo el video original. El pipeline on-premise queda configurado con `SYNTH_PER_CLIP = 0`.

## Pregunta

En la tesis se generaban unos 800 videos sintéticos por cada video original (moviepy: velocidad 0.85–1.15×; en algunas versiones rotación ±10° y ruido gaussiano en la imagen), luego MediaPipe y la ventana central de 30 cuadros. Para los clips de signantes nuevos (3 a 6 tomas por palabra) se había propuesto generar unas 10 a 12 variantes por toma. La duda: ¿hace falta, si el entrenamiento ya aplica aumento en línea sobre los puntos?

## Diseño

- **Mismo modelo y entrenamiento en todas las condiciones:** LSTM 64-128 (la que corre el motor nativo de la app), normalización por ventana v2, aumento en línea nuevo en cada época (`ml/scripts/retrain/norm.py`: escala, rotación ±6°, desplazamiento, velocidad 0.8–1.25×, espejo 30 %, ruido, caída de una mano) y **los mismos 4,000 pasos** (lotes de 128). Solo cambia de dónde salen las ventanas de 30 cuadros.
- **Condiciones** (150 palabras, signante base S-BASE0):

  | Condición | Datos por palabra |
  |---|---|
  | `fija` | 1 ventana: los 30 cuadros centrales del video original (como la tesis) |
  | `0` | el video original completo; en cada lote se recorta al azar una ventana de 30 cuadros válidos |
  | `10`, `50`, `200` | lo de `0` más 10, 50 o 200 secuencias sintéticas de la tesis (`LSM_DATA_03_PREP_NP/v46`, videos `_002…`) |

- **Evaluación dejando signantes fuera:** los 16 videos de oraciones de `LSM_DATA_07_VIDEOS_CASES`, con la misma lógica de decisión de la app. 10 videos son de SUJETO_1 a SUJETO_4 (70 palabras), personas que nunca entran al entrenamiento; 6 son del signante base (42 palabras). Puntos extraídos con mediapipe 0.9.2.1 y los parámetros del contrato (detección 0.85, seguimiento 0.25, complejidad 0), los mismos del entrenamiento.
- **Tres semillas por condición** y protocolo fijo: se evalúa el último paso, sin elegir épocas mirando la prueba.

## Resultados

Palabras reconocidas en orden de signantes nuevos (de 70), por semilla, y su media:

| Condición | Umbral 0.8 | Media | Precisión | Umbral 0.9 | Media | Signante base (de 42) |
|---|---|---|---|---|---|---|
| `fija` | 18 · 12 · 15 | 15.0 ± 2.4 | 0.14 | 15 · 9 · 15 | 13.0 | 41 · 38 · 40 |
| **`0` (solo original, recorte aleatorio)** | **19 · 22 · 19** | **20.0 ± 1.4** | **0.20** | **19 · 19 · 19** | **19.0** | 41 · 41 · 41 |
| `10` sintéticos | 15 · 17 · 11 | 14.3 ± 2.5 | 0.14 | 14 · 16 · 10 | 13.3 | 41 · 41 · 41 |
| `50` sintéticos | 15 · 17 · 14 | 15.3 ± 1.2 | 0.15 | 15 · 16 · 14 | 15.0 | 41 · 41 · 41 |
| `200` sintéticos | 17 · 17 · 14 | 16.0 ± 1.4 | 0.16 | 16 · 15 · 13 | 14.7 | 41 · 40 · 41 |

Referencias con la misma prueba: modelo original v46, 4/70; modelo v2 que usa hoy la app (≈190 sintéticos por palabra, época elegida mirando esta prueba), 18/70.

Controles adicionales con la condición `0`:
- **Más pasos no ayudan:** con 8,000 pasos (el doble) salió 18 y 22 de 70 en las semillas 0 y 1, igual que con 4,000 (19 y 22). Se quedan los 4,000.
- **Corrida completa de `run.py`** (misma configuración, otra ejecución): 25/70 con signantes nuevos, precisión 0.25, y 41/42 con el signante base, frente a 18/70 del modelo que usa hoy la app. Entre ejecuciones con la misma semilla hay variación de ±3 palabras (TensorFlow en CPU no es determinista), así que la cifra honesta para esta configuración es **19 a 25 de 70 (27 a 36 %)**, ya un poco por encima del modelo vigente, con menos datos y sin sintéticos.

## Lectura

1. **Los sintéticos no aportan información nueva.** Son la misma persona, el mismo encuadre y la misma seña con otra velocidad o un leve giro, y eso ya lo hace el aumento en línea, con más variedad (cada época es distinta) y sin costo de disco. En las 9 comparaciones pareadas por semilla, `0` supera a `10`, `50` y `200`.
2. **Lo que sí ayuda es usar el clip completo.** Recortar ventanas distintas del mismo video (`0`) rinde mejor que fijar la ventana central (`fija`): el modelo ve la seña empezando y terminando en distintos puntos, como pasa en la app con señas encadenadas.
3. **Los sintéticos estorban un poco** porque, con muestreo balanceado, desplazan al video original (que trae el recorte aleatorio) por ventanas centrales fijas casi idénticas entre sí.
4. **Costo:** 800 sintéticos por palabra ocupan 41 GB de video y 14 GB de puntos; los 150 originales, 300 MB.
5. **Límites:** la prueba es chica (70 palabras de 4 personas, en oraciones), así que diferencias de 1 a 3 palabras son ruido; la conclusión se apoya en que la dirección se repite en todas las semillas. Hay que repetir esta medición cuando haya signantes de la comunidad reservados para prueba (`run.py` lo hace solo).

## Decisión para el pipeline

- `SYNTH_PER_CLIP = 0` en `ml/pipeline/run.py`: no se generan videos sintéticos, ni para la base ni para las tomas nuevas. Cada toma entra completa y el aumento ocurre en línea.
- El muestreo es balanceado por palabra y por signante: una persona con 6 tomas, o la base con su historial, no pesa más que alguien con 3. Así, cada signante nuevo suma diversidad real, que es lo que falta (ver `reentrenamiento_experimental_2026-12-16.md`).
- Si en el futuro se quiere volver a probar sintéticos: `python ml/pipeline/run.py --synth 10` o `ml/pipeline/experiments/ablation_sinteticos.py`.

Reproducir: `ml/pipeline/experiments/ablation_sinteticos.py` (entorno conda `tensorflow`: TF 2.13, mediapipe 0.9.2.1). Resultados crudos en `ml/_data/experiments/` (fuera de Git).
