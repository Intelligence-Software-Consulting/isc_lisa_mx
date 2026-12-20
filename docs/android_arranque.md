# LISA Mx · Manual de arranque para Android

Para quien empieza la versión Android. Estado al 20 de diciembre de 2026, commit `2f100cb` de `main`.

La app iOS ya funciona en un iPhone real. Este repositorio tiene todo lo necesario para replicarla, menos los modelos, que son privados y se entregan aparte (sección 3). Lo más importante: **la versión iOS es la implementación de referencia**. Cuando este manual y el código Swift no coincidan, manda el código Swift de `ios/LisaCore`, que tiene pruebas.

---

## 1. Qué es LISA Mx en una frase

El teléfono funciona como intérprete: una persona oyente apunta la **cámara trasera** a una persona sorda que signa en Lengua de Señas Mexicana, y la app muestra en pantalla las palabras que reconoce. Todo se procesa en el teléfono. La app nunca graba ni sube video.

## 2. Requisitos

| Qué | Versión |
|---|---|
| Android Studio | la estable actual, con JDK 17 |
| Lenguaje y UI | Kotlin + Jetpack Compose (recomendado) |
| minSdk | 26 o superior (MediaPipe Tasks pide 24) |
| Teléfono | Android físico con cámara trasera. El emulador no sirve para la cámara ni para medir velocidad |
| Python (opcional) | 3.11, solo para regenerar pesos o comparar paridad |
| Acceso | invitación al repo privado `Intelligence-Software-Consulting/isc_lisa_mx` |

## 3. Primer día: bajar el proyecto

1. Acepta la invitación de GitHub que te manda Armando.
2. Clona el repo:
   ```bash
   git clone https://github.com/Intelligence-Software-Consulting/isc_lisa_mx.git
   cd isc_lisa_mx
   git checkout -b android/arranque
   ```
3. Crea el proyecto Android dentro de la carpeta `android/` (Android Studio → New Project → Empty Activity, ubicación `isc_lisa_mx/android`). Paquete sugerido: `mx.com.iscit.lisamx` (provisional; iOS usa `com.iscmx.lisamx`, confírmalo con Armando antes de publicar).
4. **Modelos privados.** No están en Git a propósito (el `.gitignore` bloquea `*.task`, `*.weights.bin`, `*.h5`). Armando te los pasa por un canal privado (OneDrive de ISC o similar, nunca por GitHub ni correo abierto):

   | Archivo | Qué es | Dónde va |
   |---|---|---|
   | `lstm_64_128_v2norm.weights.bin` + `.json` | modelo por defecto (re-entrenado) | `android/app/src/main/assets/model/` |
   | `lstm_64_128_v46.weights.bin` + `.json` | modelo original, opción en Ajustes | igual |
   | `holistic_landmarker.task` | detector de puntos de Google (público) | igual |

   El `.task` también se puede bajar directo:
   `curl -fL https://huggingface.co/litert-community/MediaPipe-HolisticLandmarker/resolve/main/holistic_landmarker.task -o android/app/src/main/assets/model/holistic_landmarker.task`

   Comprueba los SHA-256 con los que trae cada `.json` (`weights_sha256`). Si no coinciden, no sigas.
5. Haz commit solo de código. Antes de cada `git push`, revisa con `git status` que no aparezca ningún archivo de `assets/model/`.

## 4. Qué reutilizas tal cual (no se reescribe)

| Carpeta / archivo | Para qué |
|---|---|
| `contracts/labels.v1.json` | las 150 etiquetas **en el orden de salida del modelo** (no alfabético) |
| `contracts/model_contract.v1.json` | ventana, orden del vector, reglas de admisión, umbrales. Ver la advertencia de la sección 5.6 |
| `contracts/framing_guidance.v1.json` | estados y mensajes de la guía de encuadre ("acércate", "muestra las manos") |
| `contracts/contribution_contract.v1.json` | reglas y endpoints para que los signantes suban sus tomas |
| `ml/fixtures/v2norm_parity.json` | 7 casos: puntos crudos → normalizados → 150 probabilidades esperadas |
| `ml/fixtures/v46_parity.json` | 15 casos del modelo original con sus probabilidades de Keras |
| `assets/references/` | logo y referencia de encuadre |
| `ios/App/Resources/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png` | ícono base |
| API en `https://lisa.iscit.com.mx/api/...` | ya está en producción y sirve igual para Android |

Copia los JSON de `contracts/` a `android/app/src/main/assets/contracts/` con una tarea de Gradle, o léelos desde ahí con un enlace relativo. No los edites dentro de `android/`: si un contrato cambia, cambia en `contracts/` para las dos plataformas.

## 5. La canalización que hay que replicar

Este es el corazón. Cada paso tiene su archivo Swift de referencia.

### 5.1 Cámara
- Cámara **trasera** por defecto; frontal solo en el modo "Practica una seña".
- Horizontal preferida (16:9), vertical permitida con aviso.
- **La imagen que entra al modelo nunca va en espejo**, aunque la vista previa de la frontal sí lo esté.
- CameraX con `ImageAnalysis` (estrategia `KEEP_ONLY_LATEST`), formato RGBA_8888, a ~30 FPS.
- Referencia: `ios/Platform/Camera/CameraController.swift`.

### 5.2 Detector de puntos
- MediaPipe Tasks **HolisticLandmarker** para Android: dependencia `com.google.mediapipe:tasks-vision` (versión más reciente). Guía oficial: https://developers.google.com/edge/mediapipe/solutions/vision/holistic_landmarker/android
- Modo `VIDEO` (o `LIVE_STREAM`), con estas opciones:
  - `minPoseDetectionConfidence` 0.85 · `minFaceDetectionConfidence` 0.85
  - `minPosePresenceConfidence` 0.25 · `minFacePresenceConfidence` 0.25 · `minHandLandmarksConfidence` 0.25
- Referencia: `ios/Platform/Detection/HolisticExtractor.swift`.

### 5.3 Vector por cuadro: 226 valores, en este orden exacto

| Offset | Largo | Bloque | Contenido |
|---|---|---|---|
| 0 | 100 | pose | puntos 0 a 24 × (x, y, z, visibility). Se descartan 25 a 32 |
| 100 | 63 | mano izquierda | 21 × (x, y, z) de `leftHandLandmarks` |
| 163 | 63 | mano derecha | 21 × (x, y, z) de `rightHandLandmarks` |

- Coordenadas normalizadas tal como las da MediaPipe (x, y entre 0 y 1).
- "Izquierda" y "derecha" son las etiquetas de MediaPipe; no las intercambies.
- Bloque no detectado = ceros.
- Referencia: `ios/LisaCore/Sources/LisaCore/Inference/KeypointFrame.swift` y `HolisticConversion.swift`.

### 5.4 Ventana
- Un cuadro solo entra si tiene **pose y al menos una mano**. Si no, se ignora (no se rellena).
- Ventana de **30 cuadros, del más antiguo al más reciente**.
- Inferencia cada 2 cuadros.
- Si el teléfono procesa menos de 30 FPS, se toma el último segundo y se remuestrea a 30 cuadros por vecino más cercano.
- Se vacía la ventana tras 15 cuadros sin manos o sin pose, o cuando el encuadre deja de estar listo.
- Referencia: `Inference/SequenceWindow.swift`.

### 5.5 ¿Alguien está signando?
Antes de inferir, se descarta la ventana si las manos están en reposo: debe haber, en al menos el 25 % de los cuadros, una muñeca a menos de 0.8 anchos de hombros por debajo de la línea de hombros. Sin esta regla el modelo siempre "inventa" una palabra.
Referencia: `Recognition/SigningActivityGate.swift`.

### 5.6 Normalización (⚠️ leer)
`model_contract.v1.json` todavía describe el modelo original v46, que recibe coordenadas crudas. **El modelo por defecto hoy es v2norm**, y su `.json` trae `"preprocessing": "window_norm_v2"`. Para ese modelo hay que normalizar cada ventana antes de inferir:

1. Centro = mediana del punto medio de hombros (pose 11 y 12) en los cuadros con pose. Escala `w` = mediana del ancho de hombros medido con la relación de aspecto (mínimo 0.05).
2. En pose y manos: `x' = (x − cx)/w`, `y' = (y − cy)·aspect/w`, `z' = z/w`. Bloques ausentes siguen en 0.
3. Visibility de la pose = 1.
4. Cada mano: la muñeca queda en coordenadas del cuerpo; los otros 20 puntos se vuelven relativos a la muñeca, divididos entre |muñeca − base del dedo medio (punto 9)| (mínimo 0.001) y multiplicados por 0.25.

`aspect` = alto/ancho de la imagen: 9/16 en horizontal, 16/9 en vertical. La mediana es como la de numpy (promedio de los dos centrales si son pares).
Referencia exacta: `Inference/WindowNormalization.swift` (y `ml/scripts/retrain/norm.py`). Si el `.json` no trae `preprocessing`, no se normaliza (modelo v46).

### 5.7 Modelo
Arquitectura: BatchNormalization → LSTM 64 → LSTM 128 → Dense 64 relu → Dense 32 relu → Dense 150 softmax. Son 189,502 números float32 little-endian; el `.json` dice el offset y la forma de cada tensor (compuertas de Keras en orden i, f, c, o; épsilon de BN 0.001).

Dos caminos:
- **Recomendado para empezar: motor propio en Kotlin**, traduciendo `Inference/NativeLSTMModel.swift` y `LSTMWeights.swift` (unas 150 líneas). En iOS tarda ~7 ms por ventana y da la misma salida que Keras (diferencia máxima 1.2e-6). No necesita TensorFlow.
- Alternativa: convertir el `.h5` a TFLite y usar LiteRT. Pide el `.h5` a Armando y valida con las mismas pruebas de paridad.

### 5.8 Decisión
- Se acepta una palabra si es la moda de las últimas 10 predicciones, también es la predicción actual y su probabilidad supera **0.9**.
- No se repite la misma palabra seguida; se muestran como máximo 5.
- Tras 20 inferencias sin aceptar nada se avisa "No pude reconocer la seña".
- Se muestran los 3 mejores candidatos.
- Referencia: `Inference/DecisionPolicy.swift`, `Recognition/RecognitionPipeline.swift`, `Recognition/CandidateTracker.swift`.

## 6. Pruebas de paridad (hazlas antes de tocar la cámara)

Son pruebas unitarias JVM, sin teléfono:

1. **Normalización:** para cada caso de `ml/fixtures/v2norm_parity.json`, aplica 5.6 a `raw` con `aspect` del archivo y compara con `normalized`. Tolerancia 1e-5.
2. **Modelo v2norm:** pasa `normalized` por el motor y compara con `probabilities`. Tolerancia 1e-5. El archivo trae `weights_sha256` para confirmar que usas los pesos correctos.
3. **Modelo v46:** en `ml/fixtures/v46_parity.json`, cada caso trae `input` (30×226), `expected_class` y `keras_probabilities`.
4. **Regla de actividad:** las ventanas de los fixtures deben pasar la regla de 5.5.

Las pruebas Swift equivalentes están en `ios/LisaCore/Tests/LisaCoreTests/` (`NativeEngineTests`, `WindowNormalizationTests`, `ActivityGateTests`, `PipelineTests`). Tradúcelas una a una.

## 7. Hitos sugeridos

| Hito | Qué | Listo cuando |
|---|---|---|
| A1 | Motor Kotlin + normalización + decisión | pasan las pruebas de la sección 6 |
| A2 | Cámara trasera + HolisticLandmarker + vector 226 | se ven los puntos sobre la persona en tiempo real |
| A3 | Guía de encuadre (silueta, "acércate", "muestra las manos") con `framing_guidance.v1.json` | la silueta se pone verde con la persona bien colocada |
| A4 | Reconocimiento en vivo + top 3 + "Practica una seña" | reconoce señas del vocabulario con una persona real |
| A5 | Inicio, bienvenida, vocabulario (catálogo de `GET /api/vocabulary/catalog`), ajustes, información | navegación completa |
| A6 | Contribuir con mis señas (login Google, 3 tomas, subida de CSV) | una toma llega a `/admin` |

El diseño de cada pantalla está en `ios/Features/` (SwiftUI se lee casi como Compose).

## 8. Cómo probar en el teléfono (cada hito desde A2)

1. Teléfono en horizontal, sobre un soporte, a la altura del pecho de quien signa, a 1.5–2 m.
2. Buena luz de frente, fondo liso, la persona visible de la cabeza a la cintura con las dos manos.
3. Revisa:
   - [ ] La silueta pasa a verde y el mensaje cambia cuando la persona se acerca o se aleja.
   - [ ] Con las manos abajo no aparece ninguna palabra.
   - [ ] Una seña clara del vocabulario aparece en menos de 2 segundos.
   - [ ] La misma seña repetida no se duplica en pantalla.
   - [ ] Cambiar a vertical muestra el aviso y sigue funcionando.
   - [ ] FPS del detector ≥ 15 (muéstralo en una pantalla de diagnóstico).
4. Anota en cada prueba: modelo de teléfono, FPS, palabras probadas, cuáles salieron bien. Guarda los resultados en `evaluations/android_AAAA-MM-DD.md`.

Ojo: el modelo aún reconoce mucho mejor a la persona con la que se entrenó que a personas nuevas. Que fallen palabras con otros signantes es esperado y no es un error del código Android, siempre que pasen las pruebas de paridad.

## 9. Contribuir con mis señas (hito A6)

- Login con Google usando Credential Manager. Crea un cliente OAuth **Android** en el proyecto de Google Cloud `lisa-mx` (paquete + SHA-1 de tu llave de depuración y luego de la de publicación) y pasa el **ID de cliente web** como `serverClientId`. Armando debe poner ese ID web en la variable `GOOGLE_ANDROID_CLIENT_ID` de Azure; la API ya la acepta (`web/api/src/shared/auth.js`).
- El token va en el encabezado `X-Lisa-Id-Token` (no en `Authorization`).
- Endpoints: `GET /api/app/session`, `POST /api/app/register`, `GET /api/app/assignments`, `POST /api/app/uploads`, `POST /api/app/uploads/{id}/commit`, `GET /api/app/clips`, `DELETE /api/app/clips/{id}`, `POST /api/app/suggestions`, `DELETE /api/app/me`.
- **Nunca se graba ni se sube video.** Se sube un CSV sin encabezado de 230 columnas por cuadro: `VIDEO_SAMPLE, CLASSIFICATION, FRAME, TIMESTAMP(ms)`, y luego **mano derecha 63 | mano izquierda 63 | pose 100** (este orden del CSV es distinto al del modelo, a propósito: es el formato de la tesis).
- La persona debe quedar en verde toda la toma o se corta y se repite. Mínimo 15 cuadros con puntos por segundo.
- Detalle completo: `docs/contribucion_signantes.md` y `contracts/contribution_contract.v1.json`. Referencia Swift: `ios/Features/Contribute/` y `ios/LisaCore/Sources/LisaCore/Contribution/`.

## 10. Reglas de producto que ya se decidieron

- En textos para el usuario di "teléfono" o "dispositivo", nunca "iPhone" ni "Android".
- Colores: negro, blanco y rojo ISC `#D9121B`. La señal de "listo" es **verde** (`#34C759` trazo, `#15803D` etiqueta), no roja.
- No hables de "150 palabras": el vocabulario crece con la comunidad.
- Nunca publiques cifras de precisión ni digas que el modelo aprendió de una sola persona.
- "Escuchar" (voz) está oculto por ahora.
- Apoyos económicos: "Apoya el desarrollo" (no "donativo"), detrás de un interruptor. En Android sería Google Play Billing; aún no se implementa.
- Correo de contacto y privacidad: contacto@iscit.com.mx.

## 11. Pendientes conocidos

- Actualizar `model_contract.v1.json` para que describa v2norm como modelo por defecto (hoy eso vive en el `.json` de los pesos y en este manual).
- La paridad entre el MediaPipe de entrenamiento (Python 0.9.2.1) y MediaPipe Tasks en el teléfono no se ha medido ni en iOS. Si en Android salen puntos raros, compáralos con `ml/scripts/compare_parity.py`.
- Bundle/paquete definitivo y cuenta de Google Play Console de ISC.

## 12. Flujo de trabajo con Git

- Trabaja en ramas `android/...` y abre pull requests hacia `main`.
- No subas modelos, llaves (`*.jks`, `*.keystore`), `local.properties` ni `google-services.json`.
- Si cambias algo de `contracts/`, `ml/` o `web/`, avisa a Armando: lo usa también la app iOS y el sitio.
