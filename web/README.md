# Sitio web de LISA Mx (lisa.iscit.com.mx)

Página pública, registro de contribuyentes con Google y API para que la app suba clips de signantes.

```
web/
  site/                     sitio estático (Azure Static Web Apps)
    index.html              página de inicio
    registro.html           registro rápido con Google (5 pasos)
    contribuir.html         grabar señas y proponer palabras desde el navegador (solo puntos)
    assets/mediapipe/1.5.0/ MediaPipe Tasks (Apache 2.0) y su modelo público, servidos desde el sitio
    admin/                  panel de administración (Microsoft de ISC, rol admin)
    js/track.js             medición propia y anónima de visitas y clics
    legal/                  aviso de privacidad, consentimiento de imagen, términos
    staticwebapp.config.json  Google como proveedor, encabezados de seguridad
  api/                      Azure Functions (Node 20) administradas por Static Web Apps
    src/functions/          contributors, clips, vocabulary, events (medición), admin (roles y métricas)
    src/shared/metrics.js   eventos permitidos, resumen del panel y reglas de acceso, con pruebas
    src/shared/logic.js     reglas (3 tomas, conteo, rutas) con pruebas
    data/                   labels.v1.json (copia de contracts/) y línea base por palabra
docs/contribucion_signantes.md   flujo completo en web y app
contracts/contribution_contract.v1.json   reglas compartidas iOS, Android y API
```

## Qué es real y qué está simulado

| Parte | Estado |
|---|---|
| Página, textos y diseño | Listo para publicar |
| Botones App Store y Google Play | Simulados: abren un aviso de "muy pronto" |
| Aportaciones económicas | Código listo con Stripe; no cobra hasta poner las llaves en Azure (ver «Pagos») |
| Inicio de sesión con Google | Real al publicar en Azure (plan Standard) |
| Registro y consentimientos | Real: API + Azure Table Storage |
| Subida de tomas (CSV de puntos) y conteo | Real: desde iOS, Android y `contribuir.html` |
| Panel de administración (`/admin/`) | Real al registrar la app en Entra ID (ver abajo); vista previa local con datos de ejemplo |
| Medición de visitas y clics | Real: propia, anónima, sin cookies |
| Textos legales | Borradores para revisión jurídica; campos en amarillo por completar |

## Probar en tu Mac

```bash
cd web/site && python3 -m http.server 8080      # sitio en modo demostración (sin Google)
cd web/api && npm install && npm test           # pruebas de reglas y métricas
```

Con API y Google locales: `npm i -g @azure/static-web-apps-cli azure-functions-core-tools@4 azurite`, luego `azurite &` y `swa start web/site --api-location web/api` (copia `local.settings.sample.json` a `local.settings.json`).

## Publicar en Azure (lo ejecutas tú)

1. **Credenciales de Google** (console.cloud.google.com › APIs y servicios › Credenciales):
   - Cliente OAuth tipo *Aplicación web*. URI de redirección: `https://lisa.iscit.com.mx/.auth/login/google/callback` (y la URL `*.azurestaticapps.net` mientras pruebas).
   - Cliente OAuth tipo *iOS* para la app (bundle `com.iscmx.lisamx`); su ID va en `GOOGLE_IOS_CLIENT_ID`.
   - Pantalla de consentimiento: nombre LISA Mx, logo, enlace a `/legal/privacidad.html`.
2. **Recursos** (región *Mexico Central* para la cuenta de almacenamiento):
   ```bash
   az group create -n rg-lisa-mx -l mexicocentral
   az storage account create -n stlisamx -g rg-lisa-mx -l mexicocentral --sku Standard_ZRS --min-tls-version TLS1_2 --allow-blob-public-access false
   az storage container create --account-name stlisamx -n lisa-contrib --auth-mode login
   az staticwebapp create -n swa-lisa-mx -g rg-lisa-mx -l eastus2 --sku Standard \
     --source https://github.com/Intelligence-Software-Consulting/isc_lisa_mx --branch main \
     --app-location web/site --api-location web/api --login-with-github
   ```
   Static Web Apps no está en todas las regiones; los datos personales viven en la cuenta de almacenamiento de México Central.
3. **Configuración de la app** (Static Web App › Configuración › Variables):
   `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `LISA_STORAGE_CONNECTION` (cadena con AccountKey de `stlisamx`), `LISA_CLIPS_CONTAINER=lisa-contrib`, `GOOGLE_IOS_CLIENT_ID`, `APPLE_BUNDLE_ID=com.iscmx.lisamx`, `LISA_AUTO_APPROVE_CONTRIBUTORS=true`.
4. **Dominio:** en el DNS de iscit.com.mx crea `CNAME lisa → <nombre>.azurestaticapps.net`, luego `az staticwebapp hostname set -n swa-lisa-mx --hostname lisa.iscit.com.mx`. El certificado HTTPS es automático.
5. Al hacer push a `main`, el flujo de GitHub Actions que crea Azure publica sitio y API.

El plan **Standard** (unos 9 USD al mes) es necesario porque Google se configura como proveedor propio; el plan gratuito solo trae GitHub y Microsoft.

## Antes de abrir el registro al público

- Completar razón social, domicilio y correo de privacidad en `legal/*.html` y pasar los tres textos por revisión jurídica.
- Si cambian los textos, subir `CONSENT_VERSION` en `site/js/registro.js` y `RULES.consentVersion` en `api/src/shared/logic.js` (la API rechaza versiones viejas y la app vuelve a pedir el consentimiento).
- Mantener `api/data/labels.v1.json` igual a `contracts/labels.v1.json`.

## Panel de administración (lisa.iscit.com.mx/admin/)

Entra con tu cuenta Microsoft de ISC (Entra ID). Solo los correos en `LISA_ADMIN_EMAILS` reciben el rol `admin`; Google nunca lo recibe.
Vista previa local con datos inventados: `cd web/site && python3 -m http.server 8080` y abre `http://localhost:8080/admin/`.

**Vocabulario propuesto por la comunidad.** Nube de palabras con lo que proponen los signantes desde la app (tamaño = personas distintas). Revísala cada cierto tiempo: el panel muestra la fecha de la última revisión y cuántas propuestas llegaron desde entonces. *Aceptar* la agrega al catálogo de la app (`GET /api/vocabulary/catalog`) y a las asignaciones, y mueve sus tomas a `vocabulario/{palabra}/` para que el pipeline las baje. *Descartar* la saca de la lista (vuelve si alguien más la propone). No requiere variables nuevas; la tabla `Vocabulary` se crea sola.

**Contribuciones de señas.** Cada persona y palabra con sus tomas, de iPhone, Android y web. *Ver* repite la animación de puntos; *Rechazar* quita la toma del conteo y del entrenamiento (se puede restaurar). *Descargar índice* baja un CSV con la ruta de cada archivo aceptado.

**Qué muestra:** visitantes únicos y páginas vistas por día, páginas, referentes y dispositivo; clics en App Store y Google Play;
embudo de signantes (clic en contribuir → registro → Google → avisos → registro completo), estado de la comunidad y estados del país;
embudo de apoyo (clic en apoyar → Aportar → registro de apoyo → pago confirmado), monto de interés y recaudado; clips aceptados,
espacio (según la API y el real del contenedor), crecimiento acumulado y cobertura del vocabulario.

**Cómo mide:** `js/track.js` manda eventos a `POST /api/events` (tabla `Events`, partición por día). Sin cookies: el visitante se
identifica con un hash de IP + navegador + día + sal secreta que cambia cada día y no guarda la IP. Robots y eventos desconocidos se descartan.
Registros, clips y pagos salen de sus propias tablas (`Contributors`, `Clips`, `Donations`), no de los eventos.

**Pagos:** Stripe Checkout (`api/src/functions/donations.js`), en la cuenta de ISC que comparten vemiinvitación, IRIS y Konyeka. Los de LISA llevan `metadata.product = "lisa"`. Se encienden solos al definir en Azure `STRIPE_SECRET_KEY` y `STRIPE_WEBHOOK_SECRET`.
Con llaves de prueba el botón solo cobra (simulado) en `/?pagos=prueba#apoya` y esos pagos no suman en el panel. El webhook va a
`https://lisa.iscit.com.mx/api/donations/webhook` con los eventos `checkout.session.completed`, `checkout.session.async_payment_succeeded` y `charge.refunded`.
Los apoyos de las apps se consultan en App Store Connect y Play Console. Pasos: `docs/apoyos_1hoja.pdf`.

### Activarlo (lo ejecutas tú)

1. Confirma el tenant de ISC. `staticwebapp.config.json` trae `8937cae8-7666-4b5e-87eb-3157a37e3a01`, que es el tenant del dominio iscit.com.mx:
   ```bash
   az account show --query tenantId -o tsv   # debe ser el mismo; si no, cámbialo en openIdIssuer
   ```
2. Registra la aplicación en Entra ID (solo cuentas de ISC):
   ```bash
   az ad app create --display-name "LISA Mx Admin" --sign-in-audience AzureADMyOrg --enable-id-token-issuance true \
     --web-redirect-uris https://lisa.iscit.com.mx/.auth/login/aad/callback https://proud-plant-0eb296710.6.azurestaticapps.net/.auth/login/aad/callback
   APP_ID=$(az ad app list --display-name "LISA Mx Admin" --query "[0].appId" -o tsv)
   az ad sp create --id $APP_ID
   SECRET=$(az ad app credential reset --id $APP_ID --display-name swa-lisa-mx --years 2 --query password -o tsv)
   ```
3. Variables de la Static Web App (revisa después con `az staticwebapp appsettings list -n swa-lisa-mx` que las anteriores sigan ahí):
   ```bash
   az staticwebapp appsettings set -n swa-lisa-mx -g rg-lisa-mx --setting-names \
     ENTRA_CLIENT_ID=$APP_ID ENTRA_CLIENT_SECRET=$SECRET \
     LISA_ADMIN_EMAILS=tu-correo@iscit.com.mx LISA_ADMIN_TENANT_ID=8937cae8-7666-4b5e-87eb-3157a37e3a01 \
     LISA_ANALYTICS_SALT=$(openssl rand -hex 32)
   ```
   Para sumar administradores, agrega correos separados por coma en `LISA_ADMIN_EMAILS`. El rol se asigna al iniciar sesión: tras cambiarlo, sal y vuelve a entrar.
4. Haz commit y push; el flujo de GitHub Actions publica. Abre `https://lisa.iscit.com.mx/admin/` y entra con Microsoft.

**Crecimiento de la tabla Events:** con poco tráfico se lee directo (hasta 365 días). Si pasa de unos 100 mil eventos al mes, conviene
un resumen diario nocturno y borrar eventos crudos de más de 13 meses.
