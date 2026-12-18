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
   └─ Mi contribución: clips enviados, borrar clips, retirar mi participación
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
2. **Encuadre:** se reutiliza `FramingStateMachine` con la **cámara frontal** (la persona se graba a sí misma) o la trasera si alguien más le graba. El archivo se guarda **sin espejo**. No se graba hasta que el encuadre esté en verde.
3. **Toma:** cuenta regresiva 3-2-1, graba hasta 4 s; se detiene sola cuando las manos bajan. Mientras graba, `HolisticExtractor` calcula los 226 valores por cuadro (mismo orden POSE100 | LH63 | RH63).
4. **Control de calidad en el dispositivo** antes de pedir subida: duración 0.8 a 4 s, ≥ 24 FPS, ≥ 80 % de cuadros con pose y al menos una mano. Si falla, mensaje concreto ("No se vieron tus manos, súbelas un poco") y repetir.
5. **Revisar:** reproduce la toma; "Enviar" o "Repetir". Nada se sube sin este paso.
6. Repetir hasta 3 tomas. Al completar: "¡hospital completa! Ya somos 4 de 10".

### Subida (resistente a mala conexión)
- `POST /api/app/uploads` → `videoUrl` y `keypointsUrl` (SAS de 15 min, solo crear/escribir esa ruta).
- `PUT` directo a Blob con `URLSession` en segundo plano; reintentos con espera creciente.
- `POST /api/app/uploads/{id}/commit` → el servidor verifica tamaño y que existan ambos archivos, marca la toma como aceptada y actualiza el conteo.
- Cola local cifrada (Data Protection Complete) para tomas pendientes; se borran del teléfono al confirmar.

### Proponer vocabulario
- Palabra, significado breve, región o contexto donde se usa. Si ya existe, la app lo dice y lleva a grabarla.
- 3 tomas con el mismo flujo, `kind = suggestion`. Estado visible: en revisión, aceptada, no aceptada.

### Mi contribución
- Lista de clips con borrar uno a uno (`DELETE /api/app/clips/{id}`).
- **Retirar mi participación** (`DELETE /api/app/me`): confirma con texto claro de lo que pasa (borrado en ≤ 30 días, modelos ya publicados).

## 3. Conteo frente a lo que ya tenemos

- `api/data/vocab_baseline.v1.json` guarda los signantes que ya teníamos por palabra (hoy 1: el signante del conjunto MSL-150 v46).
- Un signante **cuenta** para una palabra cuando tiene ≥ 3 tomas aceptadas. Tomas extra (hasta 6) se guardan, pero no suman otro signante.
- `signers = baseline + signantes de la comunidad`. Meta: 10 por palabra. El avance público (`GET /api/vocabulary/progress`) solo muestra números agregados.
- Si una revisión humana rechaza una toma o el signante la borra, el conteo se descuenta.

## 4. Almacenamiento organizado por palabra

Contenedor privado `lisa-contrib` (Azure Blob, cifrado en reposo, región México Central):

```
vocabulario/
  hospital/
    S-7K3Q9/
      hospital__S-7K3Q9__t01__ab12cd34.mp4
      hospital__S-7K3Q9__t01__ab12cd34.keypoints.json
      hospital__S-7K3Q9__t02__…
    S-M4P2X/…
  ambulancia/…
sugerencias/
  tamal-1a2b3c/S-7K3Q9/…
```

- Nunca hay nombre ni correo en rutas; el código `S-XXXXX` solo se relaciona con la persona en la tabla `Contributors`.
- Para entrenar, un script descarga `vocabulario/` y arma `X (N,30,226)` desde los `.keypoints.json`, agrupando por signante para validar **dejando signantes fuera** (leave-signer-out).
- Al aceptar una sugerencia se mueve a `vocabulario/{nueva_palabra}/` y se agrega a `labels.v2.json`.

## 5. Privacidad (resumen operativo)

- Video e imagen se tratan como **datos sensibles**: consentimiento expreso por escrito (casilla con firma electrónica), registro de versión, fecha y canal en la tabla `Consents`.
- Consentimiento de difusión separado y opcional (`promoAllowed`).
- Solo mayores de 18 años. Sin reconocimiento facial ni identificación automática.
- Revocación: borra clips y conteo de inmediato desde la API; un proceso nocturno verifica que no quede nada en ≤ 30 días.
- Textos: `web/site/legal/privacidad.html`, `consentimiento.html`, `terminos.html` (campos en amarillo por completar).

## 6. Pendientes para implementar en iOS

- [ ] Google Sign-In SDK y Sign in with Apple; guardar ID token en Keychain.
- [ ] Pestaña Contribuir y asistente nativo de registro.
- [ ] Grabación con `AVAssetWriter` (H.264, 1280 px, sin audio) + extracción de puntos en paralelo.
- [ ] Cola de subida en segundo plano.
- [ ] Pantalla Mi contribución con borrado y revocación.
- [ ] Interruptor `FeatureFlags.contribute` hasta que la API esté en producción.
