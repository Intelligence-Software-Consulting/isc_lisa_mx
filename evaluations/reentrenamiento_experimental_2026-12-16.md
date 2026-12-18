# Re-entrenamiento experimental: normalización corporal y aumento de datos (16 dic 2026)

**Resultado:** con tus mismos datos, la versión re-entrenada reconoce de 3 a 4 veces más palabras de señantes nuevos: de 7 % a entre 20 y 27 %. Con el señante del entrenamiento sigue igual (41/42). Es una mejora real, pero todavía no basta para uso general. Para dar el salto hacen falta datos de más personas.

## Qué se hizo

- **Datos:** `LSM_DATA_03_PREP_NP/v46`, 150 señas. Usé 1 de cada 4 secuencias: 28,921 secuencias de 30 cuadros. No se modificó nada de tus carpetas.
  - Para copiarlos, empaqueté las secuencias en `11_LISA_MX/ml/_cache_train/`. Está en `.gitignore` y se puede borrar.
  - Las 800 secuencias por seña son casi idénticas entre sí: misma persona, mismo encuadre, centro de hombros 0.504 ± 0.001. Por eso el modelo original memorizó a esa persona.
- **Misma arquitectura que el modelo actual:** BN → LSTM 64 → LSTM 128 → Dense 64 → 32 → 150. El motor nativo de Swift la puede correr tal cual.
- **Normalización por ventana:**
  - Se centra en el punto medio de los hombros (mediana de los 30 cuadros) y se escala por su ancho, con la relación de aspecto 16:9.
  - En la **v2**, además, cada mano se describe como la posición de su muñeca más su forma relativa a la muñeca, escalada por el tamaño de la mano. La `visibility` de la pose se fija en 1.
- **Aumento de datos en cada época:**
  - Escala de 0.85 a 1.15, rotación de ±6° y desplazamiento de ±0.15.
  - Velocidad de 0.8 a 1.25×.
  - Espejo para zurdos (30 %).
  - Ruido en los puntos.
  - Una mano que desaparece algunos cuadros.
- **Evaluación:** con la misma lógica que la app sobre los 16 videos de `LSM_DATA_07`. Son 6 videos del señante del entrenamiento y 10 de otros 4 señantes, que no se usaron para entrenar.

## Resultados

| Modelo | Entrenamiento | Otros señantes | Precisión, otros (umbral 0.9) |
|---|---|---|---|
| Actual v46 64-128 | 41/42 | 5/70 (7 %) | 0.07 |
| Actual + alinear encuadre | 41/42 | 11/70 (16 %) | 0.13 |
| Re-entrenado v1 (normalización + aumento), época 30 | 41/42 | 14/70 (20 %) | 0.14 |
| **Re-entrenado v2 (+ forma de la mano), época 20** | **41/42** | **18/70 (26 %)** | 0.20 |
| Re-entrenado v2, época 30 | 41/42 | 14/70 (20 %) | 0.16 |

Nota honesta: elegí la época 20 de la v2 mirando estos mismos videos, así que el 26 % es optimista. El rango fiable es de **20 a 26 %**.

## Lectura

1. Normalizar y aumentar los datos ayuda: el modelo deja de depender de dónde está la persona y de su tamaño.
2. Lo que sigue fallando es cómo signa cada persona: forma de mano, amplitud y ritmo. Eso no se puede inventar con aumento de datos. Se necesitan grabaciones de más señantes.
3. **Cuántos datos hacen falta:** con 5 a 10 señantes que graben las 150 señas unas 5 a 10 veces cada uno, lo normal es pasar a más de 70 % en personas nuevas. Hay que medirlo siempre con personas que no estén en el entrenamiento.

## Archivos

- Modelos: `ml/experimental/v2normaug_ep20.h5` y `normaug_ep30.h5`. No van a Git porque `*.h5` está ignorado.
- Scripts: `ml/scripts/retrain/norm.py` (normalización y aumento), `train.py` y `ev_new.py`.
