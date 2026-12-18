# Del clip al modelo: pipeline on-premise (diseño futuro)

> Nota de diseño, 18 dic 2026. **No está construido.** Lo iremos definiendo poco a poco.

## Idea

- **La nube es respaldo y punto de entrada.** La app sube cada clip (video + puntos corporales) a Azure Blob Storage
  (`stlisamx`, contenedor `lisa-contrib`, México Central), organizado por palabra y signante. El panel `/admin/` muestra cuánto crece.
- **El paso de clip a dato ocurre en un equipo local de ISC.** Ahí se descargan los clips nuevos, se procesan, se entrena
  y se producen nuevas versiones del modelo con más signantes y más diversidad, para mejor desempeño con personas nuevas.
- **Se parte de la base actual** (MSL-150 y datos LSM existentes); ya no hace falta generar tanto video sintético.

## Flujo propuesto

1. **Descarga incremental.** Un script en el equipo local lista los clips `accepted` posteriores a la última corrida
   (tabla `Clips`, campo `committedAt`) y los baja con `azcopy` o el SDK. Respeta revocaciones: si el clip ya está `deleted`, se borra también en local.
2. **Revisión.** Revisión humana rápida (seña correcta, encuadre); los rechazados se marcan `rejected` en la nube para que dejen de contar.
3. **Extracción.** MediaPipe Holistic con el mismo contrato del modelo (226 valores por cuadro, orden pose | mano izquierda | mano derecha,
   ver `contracts/model_contract.v1.json`). Se guardan las secuencias junto con el código de signante, nunca su nombre.
4. **Aumento moderado.** De las 3 tomas por signante y palabra, generar **unas 10 a 12 variantes por clip** (decisión aún abierta)
   con los mismos estándares del modelo actual: velocidad (re-muestreo temporal), inclinación (rotación leve) y ruido gaussiano en los puntos.
   Ya no 800 variantes por clip como antes: la diversidad debe venir de personas reales.
5. **Entrenamiento y evaluación.** Validación por signante (dejar fuera signantes completos) para medir desempeño con personas nuevas.
   Comparar contra el modelo vigente antes de publicar.
6. **Publicación.** Exportar pesos (`ml/scripts/export_weights.py`), prueba de paridad Python ↔ Swift y nueva versión en la app.

## Pendiente de decidir

- Número exacto de variantes por clip (10-12) y rangos de velocidad, inclinación y ruido.
- Frecuencia de reentrenamiento (por meta de signantes o por calendario).
- Hardware del equipo local y dónde se guardan los respaldos de las secuencias.
- Si los puntos corporales que manda la app bastan o se re-extraen siempre del video.
