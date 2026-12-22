# Regla de decisión «racha estable» (22 dic 2026)

**Problema reportado:** al empezar a signar salían palabras previas (orina, popo…), luego la correcta (hospital) y después otra vez palabras falsas.

**Causa:** con la ventana deslizante, las ventanas de transición (manos subiendo o bajando) traen media seña y el modelo las clasifica con 98-99 % como otra palabra. La regla anterior (moda de las últimas 10, sin exigir 10 predicciones) aceptaba esas palabras con 1 a 3 votos.

## Regla nueva (iOS `DecisionPolicy` y Android `DecisionPolicy.kt`)

1. Se acepta una palabra solo si queda en primer lugar con p ≥ 0.9 en ventanas consecutivas durante ≥ 0.45 s.
2. Al bajar las manos se cierra el episodio. Si no se aceptó nada, gana la palabra con más evidencia (≥ 3 ventanas y 1.5× la segunda); si no, «No pude reconocer».
3. La compuerta «¿hay seña?» exige manos arriba en ≥ 40 % de los cuadros (antes 25 %).
4. La fila «Quizá» (candidatas en vivo) solo aparece con el diagnóstico activado.

## Relación con la tesis

La tesis usa una votación por mayoría de 10 predicciones consecutivas (umbral 0.8) y evalúa por intervalos fijos de 2 s. En sus conclusiones propone como trabajo futuro la **segmentación automática basada en cambios cinemáticos**. La regla nueva implementa esa idea (la compuerta de manos cierra cada seña) y endurece la votación: exige una racha consecutiva en lugar de mayoría.

## Resultados con los 16 videos narrativos reales (LSM_DATA_07, modelo v2)

| Regla | Señante del entrenamiento: recall / precisión / emitidas | Otros 4 señantes: recall / precisión / emitidas |
|---|---|---|
| App anterior (moda 10, p > 0.9) | 41/42 (98 %) / 0.61 / 67 | 19/70 (27 %) / 0.21 / 91 |
| Tesis (≥ 10 predicciones, p > 0.8) | 41/42 (98 %) / 0.59 / 70 | 16/70 (23 %) / 0.17 / 95 |
| Tesis + compuerta (p > 0.9) | 41/42 (98 %) / 0.63 / 65 | 16/70 (23 %) / 0.20 / 82 |
| **Racha 0.45 s + compuerta 0.4 (elegida)** | **40/42 (95 %) / 0.95 / 42** | 9/70 (13 %) / 0.26 / 34 |
| Racha 0.35 s | 41/42 (98 %) / 0.91 / 45 | 11/70 (16 %) / 0.22 / 49 |
| Racha 0.40 s | 41/42 (98 %) / 0.93 / 44 | 9/70 (13 %) / 0.20 / 46 |
| Racha 0.60 s | 37/42 (88 %) / 0.97 / 38 | 5/70 (7 %) / 0.19 / 26 |

Ejemplo, caso 2 con el señante del entrenamiento (historia: AHORA YO MAL MAREO DOLOR HOSPITAL IR DOCTOR):
- Antes: DESCANSAR RECIBIR AHORA COCINAR YO HIJA POPO MAL HIJA SIEMPRE MAREO PENE DOLOR HOSPITAL IR AMBULANCIA ESPOSO DOCTOR
- Ahora: AHORA YO MAL MAREO DOLOR HOSPITAL IR DOCTOR

**Lectura:** la regla nueva elimina casi todas las palabras falsas. Con otras personas el modelo sigue reconociendo poco; eso no lo arregla ninguna regla, lo arreglan más señantes en el entrenamiento (programa de contribución).

Puntos extraídos con MediaPipe Python 0.10.21 (0.85/0.25, complejidad 0); motor nativo Swift con los pesos v2. Simulación adicional: `ios/LisaCore/Tests/LisaCoreTests/StreamDecisionTests.swift` (y su par en Kotlin).
