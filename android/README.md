# LISA Mx · Android

App Android con las mismas funciones que la de iOS: Reconocer (cámara trasera, guía verde, top 3),
Practica una seña, calificación ✓/✗, Vocabulario vivo (Reconoce / Aprendiendo), Configuración (con «Prueba con un video»),
Acerca de, Privacidad y «Contribuir con mis señas» (login con Google; se sube **solo** el CSV de puntos, nunca video).

## Estructura

| Módulo | Qué es |
|---|---|
| `lisacore/` | Kotlin puro (JVM). Port de `ios/LisaCore`: contratos, encuadre, ventana, normalización v2, LSTM nativa, decisión, reconocimiento, práctica, cliente de la API, CSV de tesis, cola de subida. Con pruebas de paridad. |
| `app/` | App Compose: CameraX + MediaPipe Tasks (HolisticLandmarker), pantallas, Credential Manager. |

Los contratos (`../contracts/*.json`) se copian a los assets al compilar: hay una sola fuente de verdad.

## Primera vez

1. Android Studio reciente (JDK 17+), SDK 36.
2. Modelos privados (no van en Git): `bash android/scripts/copy_models.sh` los copia desde `ios/App/Model`
   a `android/app/src/main/assets/model/` (carpeta ignorada por Git). Sin ellos la app abre en modo simulado y lo dice en Acerca de.
3. `android/local.properties` (ignorado por Git):

   ```properties
   sdk.dir=/Users/<tu usuario>/Library/Android/sdk
   # ID de cliente OAuth **web** de Google (el mismo que GOOGLE_ANDROID_CLIENT_ID de la API)
   lisa.googleServerClientId=XXXXXXXX.apps.googleusercontent.com
   # Opcional; por defecto https://lisa.iscit.com.mx
   # lisa.apiBaseUrl=https://lisa.iscit.com.mx
   ```

   Para que Google acepte el inicio de sesión también hace falta un cliente OAuth **Android** en la misma
   consola de Google con el paquete `mx.com.iscit.lisamx` y la huella SHA-1 de tu llave de depuración
   (`./gradlew signingReport`).

## Comandos

```bash
cd android
./gradlew -p lisacore test        # núcleo: 71 pruebas (paridad con Keras/Python si están los pesos)
./gradlew :app:assembleDebug      # APK en app/build/outputs/apk/debug/
./gradlew :app:installDebug       # instala en el teléfono conectado por USB
./gradlew :app:bundleRelease      # AAB firmado para Google Play (ver abajo)
```

## Publicar

Pasos completos en `docs/android_arranque.html` (sección «Publicar en Play»). La firma se lee de `local.properties`:

```properties
lisa.release.storeFile=/ruta/fuera/del/repo/lisa-upload.jks
lisa.release.storePassword=…
lisa.release.keyAlias=upload
lisa.release.keyPassword=…
```

`bundleRelease` se detiene si faltan los modelos, para no publicar nunca una versión simulada.
Sube `versionCode` en `app/build.gradle.kts` en cada versión.

## Probar en el teléfono

- Bienvenida → introducción (4 páginas) → Inicio.
- Reconocer con la trasera, en horizontal y en vertical (aviso de menor precisión). La silueta se pone verde con «Listo para signar».
- Configuración → «Mostrar diagnóstico»: FPS (el contrato espera ~30) y latencia por ventana.
- Practica una seña con la frontal.
- Vocabulario: filtros Todas / Reconoce / Aprendiendo; jalar para actualizar.
- Contribuir: entrar con Google, registro, grabar 3 tomas, revisar la figura de puntos y enviar. Mi contribución: borrar tomas, cerrar sesión, retirar participación.

## Pendientes conocidos

- Paridad de puntos MediaPipe Android vs Python sin medir: usa Configuración → «Prueba con un video» y `ml/scripts/compare_parity.py`.
- Paquete `mx.com.iscit.lisamx` provisional.
- «Apoya el desarrollo» usa Google Play Billing (`platform/support/TipStore.kt`). Solo cobra en una versión instalada desde Google Play con los cinco productos `lisamx.apoyo.*` activos; ver `docs/apoyos_1hoja.pdf`.
