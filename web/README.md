# Sitio web de LISA Mx (lisa.iscit.com.mx)

Página pública, registro de contribuyentes con Google y API para que la app suba clips de signantes.

```
web/
  site/                     sitio estático (Azure Static Web Apps)
    index.html              página de inicio
    registro.html           registro rápido con Google (5 pasos)
    legal/                  aviso de privacidad, consentimiento de imagen, términos
    staticwebapp.config.json  Google como proveedor, encabezados de seguridad
  api/                      Azure Functions (Node 20) administradas por Static Web Apps
    src/functions/          contributors, clips, vocabulary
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
| Aportaciones económicas | Simuladas: guardan el monto de interés en el registro; no cobran |
| Inicio de sesión con Google | Real al publicar en Azure (plan Standard) |
| Registro y consentimientos | Real: API + Azure Table Storage |
| Subida de clips y conteo | API lista y probada contra Azurite; falta la pantalla en la app |
| Textos legales | Borradores para revisión jurídica; campos en amarillo por completar |

## Probar en tu Mac

```bash
cd web/site && python3 -m http.server 8080      # sitio en modo demostración (sin Google)
cd web/api && npm install && npm test           # 9 pruebas de reglas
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
