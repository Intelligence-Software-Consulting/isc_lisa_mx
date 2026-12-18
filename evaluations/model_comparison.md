# Comparación LSTM 128–128 vs 64–128 (v46)

Comparación del 14 de diciembre de 2026. Los pesos se copiaron de la Mac en modo de solo lectura y sus SHA-256 coinciden con los del contrato.

## Resumen

| | **LSTM 128–128 v46** | **LSTM 64–128 v46** |
|---|---|---|
| SHA-256 | `6efbdd23…ec75` | `0e10c09d…9372f` |
| Tamaño y parámetros | 4.0 MB, 329,534 parámetros | 2.3 MB, 189,502 parámetros |
| Precisión, señas aisladas (prueba 80/20, CSV v46) | **0.9961** | 0.9893 |
| Recall, señas aisladas | **0.9916** | 0.9752 |
| Val. cruzada de 5 pliegues | no se hizo | exactitud 0.9915, recall macro 0.9809 |
| **SR en narrativas** (rango entre 4 configuraciones) | 47.7 – 56.8 % | **56.8 – 63.6 %** |
| **KD en narrativas** | 81.8 – 90.9 % | **84.1 – 93.2 %** |
| Latencia por ventana (CPU x86, TF 2.13) | 4.2 ms | 3.9 ms |

- **SR (Sequential Recall):** la seña aparece en su intervalo de 2 s.
- **KD (Keyword Detection):** la seña aparece en cualquier momento del video.
- **Total de palabras:** 44 en 6 videos. Dos de ellas, TRABAJO y VER, no están en el vocabulario, así que el SR máximo alcanzable es 95.5 %. Cada palabra pesa 2.3 puntos.

## SR por configuración

| Configuración | 128–128 | 64–128 | v45 64–128 (referencia) |
|---|---|---|---|
| Cuaderno original: 800×500, ventana del más reciente al más antiguo | 47.7 | 56.8 | 52.3 |
| 800×500, del más antiguo al más reciente | 54.5 | 61.4 | 54.5 |
| 16:9 nativo, del más reciente al más antiguo | 50.0 | **63.6** | 59.1 |
| 16:9 nativo, del más antiguo al más reciente (contrato) | **56.8** | 59.1 | 59.1 |

El filtro de admisión (descartar cuadros sin manos) casi no cambió los resultados: solo mejoró la 64–128 en 800×500 con el orden del cuaderno. El detalle por caso está en `narrative_replay_results.json`.

## Lectura

1. **En uso continuo, la 64–128 gana en las 4 configuraciones**, por 2.3 a 13.6 puntos de SR. Además pesa casi la mitad y tiene validación cruzada. La 128–128 solo gana en señas aisladas, por menos de 1 punto de precisión.
2. **Orden del más antiguo al más reciente (el del entrenamiento):** sube el KD en todos los modelos, de 82–88 % a 91–93 %, y el caso 0 llega al 100 %. En SR el efecto es mixto. Con una muestra de 44 palabras, una diferencia de 1 o 2 palabras no es concluyente. El contrato mantiene este orden porque es el del entrenamiento.
3. **El 16:9 nativo es igual o mejor que el redimensionado a 800×500** en 5 de los 6 pares. Apoya capturar en 16:9 sin deformar la imagen.
4. **Reproducibilidad:** con los pesos v45 y la configuración del cuaderno obtuve 52.3 % de SR. El artículo reporta 45.45 % y el CSV `CASES_PERFORMANCE` da unos 50 %. La diferencia más probable es la versión de MediaPipe: la 0.9.2.1 ya no está en PyPI y usé la **0.10.21**. Esto confirma que la paridad del landmarker es el riesgo principal para iOS.

## Límites

- No volví a evaluar las señas aisladas. Habría requerido copiar unas 3,000 secuencias de la Mac, y la copia de archivos solo funciona desde una carpeta conectada; escribir ahí habría significado modificar tus carpetas. Las métricas de señas aisladas son las de tus CSV, calculadas sobre la partición de prueba completa. Sí reconstruí los índices exactos de esa partición (`random_state=42`, estratificada sobre el vector one-hot) por si se quiere repetir la medición.
- Son 6 videos de un solo señante. Los resultados sirven para ordenar los modelos, no para estimar el desempeño en campo.

Para reproducir la medición: `extract.py`, luego `replay.py`, con Python 3.11, tensorflow-cpu 2.13.1 y mediapipe 0.10.21.
