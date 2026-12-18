# Por qué la laptop reconoce mejor que el iPhone con el mismo modelo (17 dic 2026)

**Respuesta corta:** el modelo es el mismo, pero lo que le llega al modelo no. La LSTM v46 no ve la imagen: ve 30 cuadros de 226 números (posiciones x, y, z de pose y manos en coordenadas de la imagen, sin normalizar). Esos números cambian con la cámara, la distancia, la orientación, los FPS y la versión de MediaPipe. En la laptop todo eso se parece mucho a como se grabó el entrenamiento; en el iPhone, casi nada.

## Las diferencias, de mayor a menor impacto probable

| # | Factor | Laptop | iPhone | Evidencia |
|---|---|---|---|---|
| 1 | **Encuadre y distancia** | Webcam fija a la altura de la cara, cabeza a cadera en cuadro, como en el entrenamiento (nariz y≈0.29, ancho de hombros≈0.18) | Cámara trasera en la mano de otra persona: distancia, altura y ángulo variables | v46 usa coordenadas absolutas: si la persona sale más chica, más arriba o de lado, los números son otros aunque la seña sea igual |
| 2 | **Orientación** | Siempre horizontal 16:9 | Se permite vertical | En vertical x/y se reparten en otra proporción; v46 nunca vio eso. v2 sí corrige el aspecto |
| 3 | **Quién signa** | Si es el señante del entrenamiento: 41/42 | Personas nuevas: 5/70 (7 %) | `calibracion_2026-12-16.md`, también en Python |
| 4 | **MediaPipe distinto** | Python `mp.solutions.holistic` (0.9 / 0.10), complejidad 0 | MediaPipe Tasks `HolisticLandmarker` (otro grafo, siempre corre cara, sin `model_complexity`; umbrales trasladados por suposición) | Paridad en dispositivo **sin medir** (`parity_status: pending`) |
| 5 | **FPS reales** | ~30 | Holistic completo en cada cuadro puede bajar a 15-20 FPS; se descartan cuadros tarde, así que 30 cuadros cubren más tiempo y la seña se ve "acelerada" | A 15 FPS el recall baja 0.41→0.38; remuestrear a 30 lo recupera |
| 6 | **Espejo** | Webcam normalmente no espejada al modelo | Correcto (sin espejo); pero si se prueba frente a un espejo, falla | Espejo: 0.41→0.36 |
| 7 | **Iluminación y fondo** | Interior controlado | Variable, contraluz | Afecta la confianza de manos (0.25) |

Si en la laptop signa **la misma persona** que en el iPhone y aun así la laptop gana, el problema está en los puntos 1, 2, 4 y 5 (pipeline del teléfono), no en el modelo. Eso se puede comprobar en una tarde (ver A1).

## Alternativas priorizadas para la primera experiencia

### A. Medir y corregir el pipeline (días, sin re-entrenar)

1. **Prueba decisiva de paridad.** Grabar un video con el iPhone (horizontal, 1.2 m, cabeza a cadera) y pasarlo por los dos caminos: `ParityView` en la app y `ml/scripts/compare_parity.py` en la laptop. Dice si MediaPipe Tasks entrega los mismos puntos y si el modelo da lo mismo. Ya está construido; falta correrlo.
2. **Leer los FPS reales** en el panel de diagnóstico al reconocer. Si están por debajo de ~27, construir la ventana por tiempo (último segundo remuestreado a 30 cuadros) en vez de por conteo de cuadros.
3. **Solo horizontal con v46.** Con el modelo original, bloquear la inferencia en vertical (pedir girar el teléfono). La vertical queda solo para v2.
4. **Encuadre más estricto antes de inferir**: exigir que nariz, hombros y ancho de hombros caigan dentro de los percentiles del entrenamiento (ya están en el contrato) y sugerir tripié o apoyar el teléfono.
5. **v2 por defecto** si la comparación con personas reales lo confirma: normaliza por hombros y aspecto, así tolera distancia y orientación (7 %→20-26 % con señantes nuevos, sin perder al señante original).

### B. Cambiar la experiencia para que el modelo actual luzca (1-2 semanas)

6. **Modo "Practica una seña" (verificación, no reconocimiento libre).** La app muestra una palabra y la persona la signa; solo se evalúa si esa palabra sube al primer lugar o entre las 3 primeras. Verificar 1 palabra es mucho más fácil que adivinar entre 150, y es una experiencia positiva y educativa. Además cada intento es un clip etiquetado: es la semilla del programa de signantes.
7. **Mostrar 3 candidatas** en vez de una sola palabra, y que el usuario toque la correcta. Convierte errores en correcciones útiles (y en datos etiquetados con consentimiento).
8. **Vocabulario de arranque reducido**: empezar con las 20-30 palabras que mejor generalizan entre señantes (se mide con los videos `SUJETO_1-4`) y ampliar conforme llegan datos. Menos clases = menos confusiones.
9. **Modo seña aislada**: botón "Grabar seña" de 1-2 s en vez de flujo continuo. Encaja con cómo se grabó el entrenamiento (señas sueltas).
10. **Comunicar "versión beta en aprendizaje"** y pedir ayuda: "Ayúdanos a que LISA te entienda: graba 3 veces esta seña".

### C. Re-entrenar con lo que ya hay (1-2 semanas)

11. **Incluir `SUJETO_1-4` en el entrenamiento** con validación dejando un señante fuera. Pasar de 1 a 5 señantes es el salto más grande disponible hoy, aunque sean pocos clips.
12. **Grabar al equipo** (5-10 personas, 3 repeticiones por seña del vocabulario reducido) con el iPhone, en las condiciones reales de la app. Con 5-10 señantes se espera superar el 70 %.

## Recomendación

Primero A1 y A2 (una tarde, dicen si el teléfono deforma los datos). En paralelo, B6 + B8 para la primera versión pública: una app que enseña y verifica señas genera confianza y recolecta datos, mientras el reconocimiento libre madura con la comunidad. Después C11-C12.
