# Contribución de signantes: diseño del flujo (web + app)

Versión 2026-12-18 · Estado: diseño aprobado para implementar; textos legales pendientes de revisión jurídica.

**Objetivo:** pasar de 1 signante por palabra a 10, con al menos 3 tomas por persona y palabra, para que LISA entienda a cualquier persona y no solo a quien la entrenó (hoy 7 % de aciertos con personas nuevas en el modelo original y 20 a 26 % en el experimental; ver `evaluations/reentrenamiento_experimental_2026-12-16.md`).

Reglas compartidas iOS, Android y API: [`contracts/contribution_contract.v1.json`](../contracts/contribution_contract.v1.json).

## 1. Recorrido completo

```
lisa.iscit.com.mx ── "Quiero contribuir como signante"
   └─ registro.html
        1 Cómo participar (signante / apoyo / ambos)
        2 Continuar con Google  (Static Web Apps, /.auth/login/google)
        3 Perfil breve (estado, edad, relación con LSM, mano dominante, 18+)
        4 Aviso de privacidad + consentimiento de imagen + términos (obligatorios)
          difusión, reconocimiento, correo (opcionales, separados)
        5 Usuario de contribuyente: S-XXXXX
App LISA Mx ── pestaña "Contribuir"
   ├─ Entrar con Google (misma cuenta)  ·  o Sign in with Apple (registro dentro de la app)
   ├─ Si la versión del consentimiento cambió: se muestra de nuevo antes de grabar
   ├─ Mis palabras: lista propuesta por el servidor (GET /api/app/assignments)
   ├─ Grabar palabra: ver seña de referencia → encuadre → 3 tomas → revisar → enviar
   ├─ Proponer vocabulario: palabra, significado, región → 3 tomas
   └─ Mi contribución: tomas enviadas, borrar tomas, retirar mi participación
```

## 2. En la app

### Pantalla "Contribuir" (nueva pestaña, detrás de `FeatureFlags.contribute`)
- Sin sesión: explica en dos líneas para qué sirve y ofrece **Continuar con Google** y **Continuar con Apple**. Apple es obligatorio en iOS cuando se ofrece Google (App Review 4.8).
- Con sesión y sin registro: el mismo asistente de la web (perfil + consentimientos) en nativo, `POST /api/app/register`.
- Con registro activo: tarjeta de avance personal ("12 palabras completas · 36 tomas") y lista **Mis palabras**.

### Mis palabras
- El servidor ordena: primero las que el signante dejó a medias, luego las que menos signantes tienen, para que cada toma aporte lo más posible.
- Cada fila: palabra, tomas hechas (●●○) y signantes de la comunidad (`4 de 10`).

### Grabar una palabra (3 tomas)
1. **Referencia:** nombre de la palabra y, cuando exista, video de referencia del vocabulario. Botón "Ya la conozco".
2. **Encuadre:** se reutiliza `FramingStateMachine` con la **cámara trasera**: otra persona graba a quien signa (desde el 21 dic no hay opción frontal al contribuir; los mensajes van a quien graba). Los puntos se calculan sobre la imagen **sin espejo**. No empieza hasta que la figura esté en verde.
3. **Toma (sin video):** cuenta regresiva 3-2-1, hasta 4 s; se detiene sola cuando las manos bajan. `HolisticExtractor` calcula en el teléfono los 226 valores por cuadro y la imagen se descarta al momento: **la app nunca escribe ni sube video**. Si la figura deja de estar en verde, la toma se corta y se pide repetir.
4. **Control de calidad en el dispositivo** antes de pedir subida: figura en verde toda la toma, duración 0.8 a 4 s, ≥ 15 cuadros con puntos por segundo, ≥ 80 % de cuadros con pose y al menos una mano. Si falla, mensaje concreto ("No se vieron tus manos, súbelas un poco") y repetir.
5. **Revisar:** se repite la **animación de la figura de puntos** (lo único que se enviará); "Enviar" o "Repetir". Nada se sube sin este paso.
6. Repetir hasta 3 tomas. Al completar: "¡hospital completa! Ya somos 4 de 10".

### Subida (resistente a mala conexión)
- `POST /api/app/uploads` (metadatos técnicos: duración, FPS, tamaño de imagen, cámara) → `keypointsUrl` (SAS de 15 min, solo crear/escribir esa ruta). No existe URL de video.
- `PUT` directo a Blob del **CSV de puntos** (formato de la tesis: sin encabezado, 230 columnas `VIDEO_SAMPLE, CLASSIFICATION, FRAME, TIMESTAMP` + RH63 | LH63 | POSE100; ~250 KB).
- `POST /api/app/uploads/{id}/commit` → el servidor descarga y valida el CSV (230 columnas numéricas, palabra correcta, cuadros en orden, ≥ 80 % válidos); si no cumple lo borra y rechaza. Si cumple, marca la toma como aceptada y actualiza el conteo.
- Cola local cifrada (Data Protection Complete) para tomas pendientes; se borran del teléfono al confirmar.

### Proponer vocabulario
- Palabra, significado breve, región o contexto donde se usa. Si ya existe, la app lo dice y lleva a grabarla.
- 3 tomas con el mismo flujo, `kind = suggestion`. Estado visible: en revisión, aceptada, no aceptada.

### Mi contribución
- Lista de tomas con borrar una a una (`DELETE /api/app/clips/{id}`).
- **Eliminar mi cuenta** en la app, «Retirar mi participación» en la web (`DELETE /api/app/me`): confirma con texto claro de lo que pasa (borrado en ≤ 30 días, modelos ya publicados).

## 2b. En la web (`contribuir.html`, 23 dic 2026)

- Misma cuenta de Google, mismo código S-XXXXX, mismas reglas y mismo avance que en la app: exactamente 3 tomas por palabra.
- MediaPipe Tasks corre en el navegador (`site/assets/mediapipe/1.5.0/`, servido desde nuestro dominio). El video no se guarda ni sale del equipo; la política de seguridad de la página solo permite conectarse a lisa.iscit.com.mx.
- **Solo desde el celular** (decisión de ISC, 22 dic 2026): cámara trasera y otra persona graba, igual que en la app. El servidor rechaza tomas de otra cámara. En computadora o tableta la página muestra un código QR para abrirla en el celular; ahí se puede hacer el registro, ver el avance, proponer palabras y borrar tomas.
- Antes de enviar se revisan las animaciones de puntos y se puede repetir cada una.
- Lógica en `site/js/contribuir-core.js` (sin DOM, con pruebas); pantalla en `site/js/contribuir.js`.

## 3. Conteo frente a lo que ya tenemos

- `api/data/vocab_baseline.v1.json` guarda los signantes que ya teníamos por palabra (hoy 1: el signante del conjunto MSL-150 v46).
- Un signante **cuenta** para una palabra cuando tiene ≥ 3 tomas aceptadas. Son exactamente 3 tomas por persona y palabra; no hay tomas extra (DECIDIDO 21 dic).
- `signers = baseline + signantes de la comunidad`. Meta: 10 por palabra. El avance público (`GET /api/vocabulary/progress`) solo muestra números agregados.
- Si una revisión humana rechaza una toma o el signante la borra, el conteo se descuenta.

## 4. Almacenamiento organizado por palabra

Contenedor privado `lisa-contrib` (Azure Blob, cifrado en reposo, región México Central):

```
vocabulario/
  hospital/
    S-7K3Q9/
      hospital__S-7K3Q9__t01__ab12cd34.csv
      hospital__S-7K3Q9__t02__…
    S-M4P2X/…
  ambulancia/…
sugerencias/
  tamal-1a2b3c/S-7K3Q9/…
```

- Nunca hay nombre ni correo en rutas; el código `S-XXXXX` solo se relaciona con la persona en la tabla `Contributors`.
- Para entrenar, `ml/pipeline/sync_azure.py` descarga `vocabulario/` y `extract.py` reordena cada CSV a POSE | LH | RH y arma `X (N,30,226)`, agrupando por signante para validar **dejando signantes fuera** (leave-signer-out).
- Al aceptar una propuesta en el panel (`/admin`, sección "Vocabulario propuesto por la comunidad"), sus tomas se mueven a `vocabulario/{slug}/` con la columna CLASSIFICATION ya en `{slug}`, cuentan para el avance y el pipeline (`sync_azure.py`, prefijo `vocabulario/`) las baja como cualquier palabra. La palabra aparece en el catálogo público (`GET /api/vocabulary/catalog`) y en las asignaciones de la app (a igual número de signantes, primero las nuevas). Cuando un modelo re-entrenado la incluya, se agrega a sus etiquetas (`labels.v2.json`) y la app la marca sola como "reconoce".

### Vocabulario de la comunidad (desde 20-dic-2026)

- No se fija un número de palabras en la app ni en el sitio: el vocabulario crece con cada revisión.
- Panel: nube de palabras (tamaño = personas distintas que la propusieron; en rojo las que tienen 3 o más), tabla con significado, región, tomas y fecha, y botones Aceptar / Descartar / Retirar / Reabrir. Muestra la fecha de la última revisión y cuántas propuestas llegaron desde entonces, para revisar cada cierto tiempo.
- Tabla `Vocabulary` (PK `v`, RK slug): word, status accepted|rejected|pending, decidedAt, decidedBy, note, proposersAtDecision, migratedClips.
- Una palabra descartada vuelve a "por revisar" si alguien más la propone después. Una palabra aceptada ya no se puede proponer: la app la ofrece para grabar.
- App: Vocabulario muestra "Reconoce" (modelo del teléfono) y "Aprendiendo" (aceptadas, con avance hacia 10 signantes); guarda copia local para verla sin conexión.

## 5. Privacidad (resumen operativo)

- **Desde el 20 dic 2026 no existe video de las contribuciones**: solo puntos del cuerpo y las manos (sin malla facial). Aun así los puntos se tratan como **datos sensibles**: consentimiento expreso por escrito (casilla con firma electrónica), registro de versión (2026-12-20), fecha y canal en la tabla `Consents`.
- El consentimiento opcional de difusión (`image_promotion`) se retiró: no hay videos que difundir.
- Solo mayores de 18 años. Sin reconocimiento facial ni identificación automática.
- Revocación: borra tomas y conteo de inmediato desde la API; un proceso nocturno verifica que no quede nada en ≤ 30 días.
- Textos: `web/site/legal/privacidad.html`, `consentimiento.html`, `terminos.html` (campos en amarillo por completar).

## 6. Pendientes para implementar en iOS

- [x] Google Sign-In SDK (10.1) y Sign in with Apple. Google guarda su sesión en su llavero; de Apple se guarda el identificador en Keychain y el token solo en memoria (dura 10 min).
- [x] Pantalla Contribuir (desde Inicio) y asistente nativo de registro.
- [x] Grabación con `AVAssetWriter` (H.264, 1280 px, sin audio) + extracción de puntos en paralelo.
- [x] Cola de subida persistente con reintentos al volver a la app (no en segundo plano del sistema).
- [x] Pantalla Mi contribución con borrado y revocación.
- [x] Interruptor `FeatureFlags.contribute` (encendido).
- [ ] `GOOGLE_IOS_CLIENT_ID` en `ios/project.yml` y en Azure.
- [ ] Video de referencia por palabra (hoy solo se muestra el nombre).
- [ ] Sesión propia de la API para que Apple no pida confirmar cada 10 minutos.
