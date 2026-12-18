# Calibración sin re-entrenar: resultados (16 dic 2026)

**Conclusión:** el modelo LSTM 64-128 v46 reconoce casi perfecto al señante con el que se entrenó y casi nada a otros señantes, también en Python. Ninguna calibración de la app corrige esto. Hay que re-entrenar.

## Cómo se midió

- 16 videos de `LSM_DATA_07_VIDEOS_CASES`:
  - 6 del señante del entrenamiento (los videos largos, sin `SUJETO`).
  - 10 de otros 4 señantes (`SUJETO_1` a `SUJETO_4`), con las mismas historias.
- Puntos con MediaPipe Holistic de Python 0.10.21 (0.85/0.25, complejidad 0). Es el pipeline de referencia, no el del iPhone, así que el resultado no se debe a la app.
- Misma lógica que la app:
  - La ventana de 30 cuadros solo admite cuadros con pose y al menos una mano.
  - Inferencia cada 2 cuadros.
  - Votación de 10, umbral de aceptación y sin repetir palabras consecutivas.
- Métrica: las palabras que emite la app se comparan en orden con la historia (LCS).
  - **Recall** = palabras correctas / palabras de la historia.
  - **Precisión** = palabras correctas / palabras emitidas.

## Resultados (umbral 0.8, el de la app hasta hoy)

| | Señante del entrenamiento | Otros 4 señantes |
|---|---|---|
| Recall | **41/42 (98 %)** | **5/70 (7 %)** |
| Precisión | 0.68 | 0.07 |

Ejemplo de `SUJETO_4` en el caso 0 (historia: AYER LUNES YO BEBER FRIO HOY YO CANSADO). La app emitió: AYER CANCER CAMINAR CONTAGIAR FRIO CANCER INFECCION ACCIDENTE.

## Calibraciones probadas

| Prueba | Entrenamiento | Otros señantes | Lectura |
|---|---|---|---|
| Alinear hombros y escala al encuadre del entrenamiento (fijo por video) | 41/42 | 11/70 (16 %) | Mejora poco y no resuelve. |
| Lo mismo, recalculado de forma continua | 27/42 | 8/70 | Empeora: al signar se mueven los hombros. |
| Imagen en espejo | — | recall total baja de 0.41 a 0.36 | El espejo sí afecta. No probar frente a un espejo. |
| iPhone a 15 FPS sin corregir | — | recall total baja de 0.41 a 0.38 | Remuestrear a 30 lo recupera. Medir los FPS reales en el iPhone. |
| **Umbral 0.9** | 41/42, precisión **0.84** | 4/70 | **Aplicado.** Menos palabras falsas sin perder aciertos. |
| Umbral 0.95 | 40/42 | 3/70 | Demasiado estricto. |

Los encuadres de los otros señantes no están lejos del de entrenamiento: centro x de 0.50 a 0.56 y ancho de hombros de 0.16 a 0.22, contra 0.51 y 0.18. El problema no es el encuadre, es **quién** signa.

## Cambio aplicado en la app

- `decision.accept_threshold` pasa de 0.8 a 0.9 en `contracts/model_contract.v1.json`.

## Qué requiere re-entrenar

1. **Normalización corporal** de cada cuadro: centrar en los hombros y escalar por su ancho. Se aplica igual en entrenamiento y en la app.
2. **Aumento de datos**:
   - Desplazamiento, escala y pequeña rotación.
   - Velocidad, de 0.8× a 1.2×.
   - Espejo para personas zurdas.
   - Ruido en los puntos y caída de una mano.
3. **Evaluación dejando señantes fuera**: medir siempre con personas que no estén en el entrenamiento. Los videos `SUJETO_*` sirven como prueba.
4. **Más señantes**: es lo que más mejora. El registro de signantes en la nube es el camino para conseguirlos.

Reproducir: `calib_extract.py <videos>`, luego `calib_eval.py` y `calib_eval_split.py`. Usa Python 3.11, tensorflow-cpu 2.13.1 y mediapipe 0.10.21.
