# LISA Mx Android · Guía para Windows

Para quien trabaja la versión Android desde una PC con Windows 10 u 11. Todo se hace en Windows: no hace falta una Mac. El código está en `main` del repo `Intelligence-Software-Consulting/isc_lisa_mx`, carpeta `android/`.

Los comandos son de **PowerShell**. Ábrelo desde el menú Inicio o desde la terminal de Android Studio.

---

## 1. Instalar las herramientas (una vez)

1. **Git para Windows**: https://git-scm.com/download/win. Deja las opciones por defecto, incluida «Checkout Windows-style, commit Unix-style line endings».
2. **Android Studio** (estable): https://developer.android.com/studio. Trae su propio Java (JBR); no instales otro.
3. En Android Studio → **Settings → Languages & Frameworks → Android SDK**:
   - pestaña *SDK Platforms*: **Android 16 (API 36)**.
   - pestaña *SDK Tools*: **Android SDK Platform-Tools** y, si el teléfono es Pixel, **Google USB Driver**. Con otras marcas (Samsung, Motorola, Xiaomi) instala el controlador USB del fabricante.
4. Configura Java y `adb` para PowerShell (una vez; cierra y vuelve a abrir PowerShell después):
   ```powershell
   [Environment]::SetEnvironmentVariable("JAVA_HOME", "C:\Program Files\Android\Android Studio\jbr", "User")
   $p = [Environment]::GetEnvironmentVariable("Path", "User")
   [Environment]::SetEnvironmentVariable("Path", "$p;$env:LOCALAPPDATA\Android\Sdk\platform-tools", "User")
   git config --global core.longpaths true
   ```
   Comprueba: `java -version` debe decir 17 o más, y `adb version` debe responder.

## 2. Bajar el proyecto (una vez)

Usa una carpeta corta, **sin espacios y fuera de OneDrive** (OneDrive bloquea archivos mientras Gradle compila).

```powershell
mkdir C:\dev; cd C:\dev
git clone https://github.com/Intelligence-Software-Consulting/isc_lisa_mx.git
cd isc_lisa_mx
git checkout -b android/pruebas-windows
```

## 3. Modelos privados (una vez y cada vez que ISC entregue un modelo nuevo)

No están en Git. ISC te los pasa por un canal privado (OneDrive de ISC). Son 5 archivos:

`lstm_64_128_v2norm.weights.bin` · `lstm_64_128_v2norm.weights.json` · `lstm_64_128_v46.weights.bin` · `lstm_64_128_v46.weights.json` · `holistic_landmarker.task`

Déjalos en `C:\LISA\modelos` y corre:

```powershell
cd C:\dev\isc_lisa_mx
powershell -ExecutionPolicy Bypass -File android\scripts\copy_models.ps1 -Origen C:\LISA\modelos
```

El script los copia a `android\app\src\main\assets\model\` y comprueba los SHA-256. Debe decir «SHA-256 correcto» en los dos modelos. Si dice «NO coincide», no sigas y pide otra copia.

## 4. Abrir y configurar (una vez)

1. Android Studio → **Open** → `C:\dev\isc_lisa_mx\android` (la carpeta `android`, no la raíz). Espera a que termine *Gradle Sync*.
2. Android Studio crea `android\local.properties` con la ruta del SDK. Ábrelo y agrega la línea del login con Google (el ID te lo da Armando):
   ```properties
   sdk.dir=C\:\\Users\\TU_USUARIO\\AppData\\Local\\Android\\Sdk
   lisa.googleServerClientId=XXXXXXXX.apps.googleusercontent.com
   ```
   Este archivo **nunca** va a Git.

## 5. Pruebas sin teléfono

```powershell
cd C:\dev\isc_lisa_mx\android
.\gradlew.bat -p lisacore test
```

Son las más de 70 pruebas de paridad del núcleo: confirman que Android da los mismos números que iOS y que el modelo original. Deben pasar todas antes de probar en el teléfono.

## 6. Instalar en un teléfono Android

1. En el teléfono: **Ajustes → Acerca del teléfono** → toca 7 veces **Número de compilación**. Luego **Opciones de desarrollador → Depuración por USB**.
2. Conéctalo con un cable **de datos**, acepta el aviso «¿Permitir depuración USB?» y comprueba:
   ```powershell
   adb devices
   ```
   Debe aparecer el teléfono con la palabra `device`.
3. Compila e instala:
   ```powershell
   cd C:\dev\isc_lisa_mx\android
   .\gradlew.bat :app:installDebug
   ```
   O el botón ▶ de Android Studio con el teléfono elegido arriba.
4. Abre LISA Mx → **Acerca de**. Si dice «Simulado: faltan los pesos del modelo», repite el paso 3 y vuelve a instalar.

### Login con Google en tu PC

Cada computadora que compila tiene su propia huella. Sácala así:

```powershell
.\gradlew.bat :app:signingReport
```

Copia el valor **SHA1** de la variante `debug` y mándaselo a Armando para que lo registre en Google Cloud (`lisa-mx` → Credenciales → ID de cliente **Android**, paquete `mx.com.iscit.lisamx`). Hasta entonces todo funciona menos «Contribuir».

## 7. Qué probar y cómo reportar

Teléfono en horizontal sobre un soporte, a la altura del pecho de quien signa, a 1.5–2 m, con buena luz de frente. Revisa:

- [ ] La silueta pasa a verde y el mensaje cambia cuando la persona se acerca o se aleja.
- [ ] Con las manos abajo no aparece ninguna palabra.
- [ ] Una seña clara aparece en menos de 2 segundos y no se duplica.
- [ ] En vertical aparece el aviso y sigue funcionando.
- [ ] «Practica una seña», Vocabulario y «Prueba con un video» (Configuración) funcionan.
- [ ] «Contribuir»: login con Google, 3 tomas y subida (cuando tu SHA-1 ya esté registrada).
- [ ] La calificación ✓/✗ de un reconocimiento se envía.

Anota modelo de teléfono, versión de Android, FPS (pantalla de diagnóstico) y qué palabras salieron bien. Guárdalo en `evaluations\android_AAAA-MM-DD.md`, súbelo a tu rama y abre un pull request hacia `main`:

```powershell
git add evaluations android
git status            # que NO aparezcan local.properties ni assets\model
git commit -m "Pruebas Android en <modelo de teléfono>"
git push -u origin android/pruebas-windows
```

Es normal que el modelo reconozca peor a personas nuevas que a la persona con la que se entrenó. Eso no es un error de Android si las pruebas del paso 5 pasan.

## 8. Publicar en Google Play desde Windows

Los pasos de Play Console están en la hoja `docs\publicar_android_1hoja.pdf`. Lo que cambia en Windows:

1. **Llave de subida** (una vez):
   ```powershell
   mkdir C:\llaves
   & "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore C:\llaves\lisa-upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
   ```
   Guarda la llave y su contraseña en un lugar seguro de ISC, fuera del repo.
2. En `android\local.properties` (usa `/` en las rutas para no tener que escapar):
   ```properties
   lisa.release.storeFile=C:/llaves/lisa-upload.jks
   lisa.release.storePassword=…
   lisa.release.keyAlias=upload
   lisa.release.keyPassword=…
   ```
3. En cada versión: sube `versionCode` y `versionName` en `android\app\build.gradle.kts`, y genera el paquete:
   ```powershell
   .\gradlew.bat :app:bundleRelease
   ```
   Sale `android\app\build\outputs\bundle\release\app-release.aab`. Lleva los modelos privados: súbelo **solo** a Play Console.

## 9. Problemas frecuentes

| Síntoma | Solución |
|---|---|
| `JAVA_HOME is not set` | Repite las líneas de `JAVA_HOME` del paso 1 y abre otra ventana de PowerShell |
| `SDK location not found` | Abre `android` en Android Studio para que cree `local.properties`, o escribe `sdk.dir` a mano |
| `adb devices` no muestra el teléfono | Cable de datos (no solo de carga), controlador USB del fabricante, acepta el aviso en el teléfono, prueba otro puerto |
| `unauthorized` en `adb devices` | Desbloquea el teléfono y acepta «Permitir depuración USB» |
| `.\gradlew.bat` no se reconoce | Estás en la raíz del repo: entra a `android` primero |
| `Filename too long` al clonar | `git config --global core.longpaths true` y vuelve a clonar |
| Error 429 al bajar dependencias | El servidor limitó las descargas: espera un minuto y repite |
| La app dice «Simulado» | Faltan modelos: paso 3 y vuelve a instalar |
| Login con Google falla | Tu SHA-1 aún no está registrada (paso 6) o falta `lisa.googleServerClientId` |
| `bundleRelease` se detiene por modelos | Faltan modelos en `assets\model`: paso 3 |

## Nunca

Subir a Git `local.properties`, la llave `.jks`, los modelos (`assets\model\`) ni el `.aab`. Repetir un `versionCode`. Cambiar archivos de `contracts\`, `ml\` o `web\` sin avisar a Armando: también los usan la app iOS y el sitio.
