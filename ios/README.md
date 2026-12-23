# LISA Mx · iOS (hitos 2 a 5)

LISA Mx en SwiftUI + AVFoundation. **Modo intérprete:** quien sostiene el iPhone apunta la cámara trasera a la persona que signa, la guía de encuadre le da instrucciones y la app muestra en pantalla las señas que reconoce. La cámara frontal queda como opción para practicar.

La inferencia es **real** cuando los modelos están en `ios/App/Model`:
- MediaPipe Holistic extrae los 226 valores por cuadro.
- La LSTM 64-128 v46 corre en Swift dentro del iPhone, sin red.

Si faltan los modelos, la app cae al modo simulado y lo marca con «SIMULACIÓN».

## Requisitos

- macOS con **Xcode 27.1 o posterior** (Swift 6.4) y SDK de iOS 17+. Los binarios de MediaPipe 1.3.0/1.4.0 se compilaron con Swift 6.4; con Xcode 26.x aparecen errores `Expected '{' in struct ... Swift::Sendable`.
- [XcodeGen](https://github.com/yonaskolb/XcodeGen): `brew install xcodegen`.
- iPhone físico con iOS 17+ (MediaPipe no corre en simuladores Intel y el simulador no tiene cámara).
- Python 3 con `h5py` y `numpy` para exportar los pesos.

## Construir y probar

```bash
cd ~/11_LISA_MX
bash ml/scripts/setup_models.sh        # exporta pesos (verifica SHA-256) y descarga holistic_landmarker.task
cd ios
xcodegen generate                      # vuelve a correrlo si agregas o quitas archivos
open LisaMx.xcodeproj                  # Xcode resuelve MediaPipe (SwiftPM); elige tu Team y ejecuta en el iPhone

cd LisaCore && swift test              # 67 pruebas del núcleo (paridad con Keras, contribución)
```

## Contribuir con mis señas (signantes)

Pantalla nueva desde Inicio → **Contribuir con mis señas** (`Features/Contribute`, interruptor `FeatureFlags.contribute`).

1. **Entrar.** Con Google (la misma cuenta del registro en lisa.iscit.com.mx: la API enlaza por correo verificado) o con Sign in with Apple (obligatorio en App Store si se ofrece Google). La app manda el ID token en `X-Lisa-Id-Token`.
2. **Registro.** Si la persona ya se registró en la web, entra directo. Si no, o si cambió la versión del aviso, ve el mismo formulario y consentimientos que la web (`POST /api/app/register`). Los consentimientos de imagen y términos son obligatorios para grabar.
3. **Mis palabras.** Lista que ordena el servidor (`GET /api/app/assignments`), con ●●○ tomas propias y «4 de 10 personas». También se puede buscar cualquier palabra del vocabulario.
4. **Grabar.** Cámara trasera siempre: otra persona graba a quien signa (sin opción frontal desde el 21 dic); los mensajes van a quien graba. Misma guía de encuadre que Reconocer; «Grabar» solo se activa en verde. Cuenta 3-2-1, toma de hasta 3.75 s que se corta sola al bajar las manos. **No se graba video:** MediaPipe calcula en el teléfono los 226 valores por cuadro (mismo modo que Reconocer) y la imagen se descarta. Si la figura deja de estar en verde, la toma se corta y se repite.
5. **Control de calidad en el teléfono** antes de pedir subida: figura en verde toda la toma, 0.8 a 4 s, ≥ 15 cuadros con puntos por segundo, ≥ 80 % de cuadros con pose y una mano. Si falla, dice por qué («No se vieron tus manos…»).
6. **Revisar y enviar.** La persona ve en bucle la animación de su figura de puntos (`SkeletonReplay`, lo único que se envía) y elige Enviar o Repetir. Nada se sube sin ese paso.
7. **Subida.** `POST /api/app/uploads` → `PUT` del CSV de puntos (formato de la tesis, 230 columnas, sin video) a Blob con SAS → `POST …/commit`. Si no hay red, la toma queda en una cola cifrada (`Application Support/ContribucionesPendientes`, protección completa) y se reintenta al volver a la app. Se borra del teléfono al confirmarse.
8. **Proponer palabra**: palabra, significado y región → 3 tomas con `kind = suggestion`.
9. **Mi contribución**: clips enviados (deslizar para borrar), propuestas, cerrar sesión y **Retirar mi participación** (`DELETE /api/app/me`).

La lógica sin cámara vive en `LisaCore/Contribution` y tiene pruebas (`swift test`): reglas del contrato, cliente de la API con errores en español, cola de subida que sobrevive a reinicios, control de calidad, corte automático y formato del CSV de puntos.

### Configuración pendiente (una sola vez)

1. **Google Cloud** (proyecto lisa-mx) → APIs y servicios → Credenciales → Crear credenciales → ID de cliente de OAuth → tipo **iOS**, bundle id `com.iscmx.lisamx`. Copia el **ID de cliente** y el **esquema de URL de iOS**.
2. En `ios/project.yml` pega `GOOGLE_IOS_CLIENT_ID` y `GOOGLE_REVERSED_CLIENT_ID`, y corre `xcodegen generate`. Sin esto la app solo muestra Apple.
3. **Azure** → swa-lisa-mx → Variables de entorno: `GOOGLE_IOS_CLIENT_ID` con el mismo ID (la API rechaza tokens de otros clientes) y confirma que `APPLE_BUNDLE_ID` = `com.iscmx.lisamx`.
4. **Xcode** → Signing & Capabilities: con firma automática, el archivo `App/LisaMx.entitlements` agrega **Sign in with Apple** solo. Si Xcode marca error, agrega la capacidad a mano en el App ID.

**Límite conocido:** el token de Apple dura 10 minutos y Apple no lo renueva sin servidor. Si vence, la app pide confirmar con Apple otra vez (un toque con Face ID). Con Google no pasa. Si molesta, el siguiente paso es que la API entregue su propia sesión de 30 días.

## Motor del modelo (hito 5)

- **Motor nativo en Swift.** `LisaCore.NativeLSTMModel` reproduce Keras 2.13 capa por capa: BatchNorm, LSTM64, LSTM128, Dense64, Dense32 y Dense150 softmax, con compuertas i, f, c, o. Los pesos vienen de `ml/scripts/export_weights.py`.
- **Paridad verificada.** Sobre 15 casos de `ml/fixtures/v46_parity.json` (12 secuencias reales de v46 y 3 bordes), la diferencia máxima de probabilidad frente a Keras es **1.2e-6**. La clase ganadora coincide en el 100 % de los casos.
- **Latencia.** Unos 7 ms por ventana optimizada en CPU de servidor. En el iPhone se mide con «Mostrar diagnóstico».
- **Por qué no Core ML todavía.** En Core ML la paridad solo se puede comprobar en macOS. El motor nativo sí se verifica en cada `swift test`, pesa 740 KB y no depende de conversores. Core ML queda como optimización futura detrás de la misma interfaz `InferenceEngine`.
- **Flujo continuo del contrato** (`RecognitionPipeline`):
  1. Admite un cuadro solo si tiene pose y al menos una mano.
  2. Arma una ventana de 30 cuadros en orden oldest_first.
  3. Infiere cada 2 cuadros.
  4. Vota con las últimas 10 predicciones y acepta con p > 0.8.
  5. No repite palabras consecutivas.
  6. Tras 20 inferencias sin consenso muestra «No pude reconocer la seña; intenta de nuevo».
  
  Una prueba de punta a punta con señas reales reconoce «yo» y luego «si».

## MediaPipe y paridad de puntos (hito 4)

- `Platform/Detection/HolisticExtractor.swift` usa MediaPipe Tasks `HolisticLandmarker` en modo video.
  - La imagen llega sin espejo y rotada al horizonte.
  - Los umbrales salen de `model_contract.landmarker.mobile_options`: detección 0.85 y presencia 0.25. Es una **suposición**: Tasks no tiene `model_complexity`.
- **Prueba de paridad** (Configuración → «Prueba de paridad con un video»):
  1. Elige en el iPhone un video de `LSM_DATA_07_VIDEOS_CASES`. La app exporta un JSON con los 226 valores por cuadro.
  2. En la Mac corre:
     ```bash
     python3 ml/scripts/compare_parity.py CASO_x_ios_keypoints.json ~/PhD/LSM_DATA_07_VIDEOS_CASES/CASO_x.mp4 \
         ~/PhD/LSM_DATA_04_MODEL_VERSIONS/v46/LSTM_64_128/LSTM_64_128.h5
     ```
  3. El reporte compara la presencia de pose y manos, las manos cruzadas (espejo), la diferencia por bloque, la clase ganadora y las palabras aceptadas.
- **La paridad de puntos todavía no está medida.** Se necesita tu iPhone; hasta entonces el contrato mantiene `parity_status: pending`.

## Estructura

```
contracts/                     Contratos versionados compartidos con Android
  model_contract.v1.json       Modelo LSTM 64-128 v46, 226 valores, pose|LH|RH, oldest_first
  labels.v1.json               150 etiquetas en orden de salida
  framing_guidance.v1.json     NUEVO: umbrales, tiempos y mensajes de la guía de encuadre
assets/references/             Logo maestro y referencia de encuadre (originales)
ios/
  project.yml                  Proyecto XcodeGen
  App/                         Entrada, marca, contratos, ajustes, asset catalog
  Features/                    Onboarding, Home, Recognize, Vocabulary, Info (Acerca de, Privacidad, Configuración, Apoyo)
  Platform/Camera              AVCaptureSession frontal 720p 16:9 a 30 FPS, sin grabar
  Platform/Detection           Detector provisional de encuadre con Apple Vision
  LisaCore/                    Paquete Swift sin UI: contratos, encuadre, ventana, decisión, flujo, InferenceEngine
```

## Qué hace

- **Bienvenida y launch screen:** el launch screen es estático y nativo (fondo negro + logo). Después aparece una animación breve que no bloquea y se omite con Reduce Motion.
- **Onboarding:** 4 páginas: propósito y alcance (no traduce conversaciones ni sustituye a intérpretes o atención médica), privacidad, permiso de cámara en contexto (con salida a Configuración si se negó) y tutorial opcional.
- **Inicio:** «Comenzar a reconocer», Vocabulario (las 150 etiquetas reales con búsqueda), Acerca de, Privacidad y Configuración. «Apoya el desarrollo» cobra apoyos voluntarios con StoreKit (`Platform/Support/TipStore.swift`); al correr desde Xcode usa la tienda simulada `StoreKit/LisaMx.storekit`. Alta en las tiendas: `docs/apoyos_1hoja.pdf`.
- **Reconocer:**
  - La cámara trasera es la predeterminada (modo intérprete). Los mensajes van dirigidos a quien sostiene el iPhone: «Acércate un poco», «Mueve el celular a la izquierda», «Pide que muestre las manos».
  - El botón de cámara cambia a la frontal para practicar. Solo la vista previa de la frontal se espeja; los cuadros que se analizan nunca (`mirror_model_input = false`).
  - La silueta de cabeza, hombros, torso y zonas de manos se dibuja con las medianas del contrato.
  - La silueta cambia de gris punteado a blanco y luego a rojo sólido. Cada cambio va acompañado de icono y texto, así que el color nunca es la única señal.
- **Guía de encuadre** (`FramingStateMachine`):
  - Da un mensaje de una línea por problema, en orden de prioridad.
  - Pasa a «Listo para signar» tras **0.7 s** estables.
  - Tiene histéresis de 0.35 s para que un parpadeo de manos no lo saque de «Listo».
  - Un mensaje nuevo debe persistir 0.25 s antes de mostrarse.
  - VoiceOver anuncia los cambios, como máximo uno cada 1.5 s.
- **Flujo** (`RecognitionFlow`): `permission → cameraWarmup → framing → ready → capture → inference → result/uncertain → ready`. `paused` y `error` son estados aparte.
- **Decisión** (`DecisionPolicy`): usa las reglas del contrato:
  - acepta con p > 0.8, siempre que la clase sea la moda de las últimas 10 predicciones y coincida con la actual;
  - no repite palabras consecutivas;
  - muestra como máximo 5 palabras.
  - Si no hay consenso, dice «No pude reconocer la seña; intenta de nuevo».
- **Modo manual y sin silueta:** se activan en Configuración, para personas en silla de ruedas o con cuerpos que no coinciden con la silueta.

## Suposiciones (revisar)

1. **Orientación de Reconocer: horizontal y vertical, con aviso** (decisión del 15 de diciembre). Horizontal es la preferida porque coincide con el entrenamiento 16:9. En vertical hay silueta y umbrales propios (`framing_guidance.portrait`), y un aviso fijo de menor precisión. La geometría vertical se derivó de las proporciones corporales, no de datos: hay que calibrarla. El resto de la app va en vertical.
2. **Umbrales de encuadre.** Son más amplios que el rango p5–p95 del entrenamiento para tolerar cuerpos distintos: ancho de hombros 0.13–0.23, centro 0.44–0.58 y nariz y 0.20–0.38. Luz mínima, velocidad del torso y confianza mínima son valores iniciales **sin medir**. Todos se cambian en `contracts/framing_guidance.v1.json`.
3. **Basta una mano visible** para «Listo». En el entrenamiento la mano izquierda falta en el 67 % de los cuadros.
4. **Con modelos, MediaPipe hace todo.** Da tanto el encuadre como los 226 valores. Apple Vision solo se usa en el modo simulado, cuando faltan los modelos.
5. **Mapeo de umbrales a MediaPipe Tasks.** Se tomaron 0.85 y 0.25 de Python. La API de iOS de Holistic se escribió según la documentación oficial: si algún nombre difiere en el SDK, el ajuste se limita a `HolisticExtractor.swift`.
6. **Identificador de bundle.** Es provisional (`com.iscmx.lisamx`). Cámbialo en `project.yml` por el de ISC.
7. **Icono de la app.** Es el logo completo reducido a 1024 px. Un símbolo sin texto se leería mejor en tamaños pequeños, pero no recorté ni redibujé el elefante sin tu aprobación.
8. **Rojo ISC.** Es `#D9121B`, muestreado del logo, y queda provisional hasta tener la guía oficial.

## Estado de verificación

- `LisaCore`: **42/42 pruebas pasan** con Swift 6.0.3 en Linux. Cubren contratos, orden pose|LH|RH, relleno con ceros, admisión, ventana oldest_first y paso 2, reinicios, política de decisión, direcciones de la guía desde la perspectiva del señante, umbrales y proporciones en vertical, mensajes de cámara trasera/frontal, 0.7 s, histéresis, antirrebote, flujo, paridad del motor contra Keras, conversión de MediaPipe a 226 valores y reconocimiento de punta a punta con señas reales.
- La app compiló en tu Mac en la versión de los hitos 2 y 3. **Los cambios de los hitos 4 y 5** (MediaPipe, motor real, cámara trasera y prueba de paridad) **no se han compilado todavía en Xcode**. Si salen errores, pásamelos.
- Pendiente en iPhone físico: dirección de la rotación en ambas posiciones horizontales, que la silueta coincida con tu cuerpo, umbrales de luz y estabilidad, y VoiceOver.

## Siguiente

1. Compilar con MediaPipe en Xcode 27.1+ y correr la prueba de paridad con 2 o 3 videos de `LSM_DATA_07`.
2. Medir en el iPhone los FPS efectivos (el contrato pide 30 ± 4.5) y la latencia.
3. Si la paridad falla, documentar la distribución de diferencias antes de recalibrar (contrato: no simular éxito).

## Novedades 17-dic-2026 (mejoras para la primera experiencia)

- **v2 es el modelo predeterminado** (clave nueva `recognitionModel.v2default`). El v46 original queda en Configuración y bloquea la vertical.
- **Ventana por tiempo**: si el dispositivo procesa menos de 30 FPS, se remuestrea el último segundo a 30 cuadros (`sequence.resample_to_target_fps`). A 30 FPS no cambia nada.
- **Candidatas**: Reconocer muestra las 3 palabras más probables (promedio de ~0.7 s).
- **Practica una seña** (Inicio → Practica una seña): eliges una palabra, la signas con la cámara frontal y LISA verifica solo esa palabra («¡Muy bien!», «¡Casi!» si queda entre las 3 primeras, o «Intenta de nuevo»).
- Requiere `ios/App/Model/lstm_64_128_v2norm.weights.{bin,json}` (copiar de `ml/experimental/` o correr `ml/scripts/setup_models.sh`) y volver a correr `xcodegen generate` por los archivos nuevos.

### 18-dic-2026

- **Regla «¿hay seña?»** (`LisaCore.SigningActivityGate`): no se infiere si en la ventana ninguna muñeca sube al espacio de signado (menos de 0.8 anchos de hombros bajo la línea de hombros en ≥25 % de los cuadros). Todas las ventanas reales del entrenamiento pasan; las manos en la cintura o el regazo no.
- Zonas de manos de la silueta más chicas.
- **Prueba con un video** (Configuración): acepta videos de Fotos o Archivos, corrige la rotación del video, procesa con el mismo camino que la cámara y muestra en pantalla detección de pose/manos, palabras reconocidas y lo que más vio el modelo. El JSON para `compare_parity.py` sigue disponible.
