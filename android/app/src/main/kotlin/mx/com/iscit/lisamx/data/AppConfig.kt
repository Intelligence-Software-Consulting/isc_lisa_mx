package mx.com.iscit.lisamx.data

import android.os.Build
import mx.com.iscit.lisamx.BuildConfig

/** Configuración que viene de Gradle (`local.properties`, nunca en Git). */
object AppConfig {
    val apiBaseUrl: String get() = BuildConfig.API_BASE_URL.takeIf { it.startsWith("https://") } ?: "https://lisa.iscit.com.mx"

    /** ID de cliente OAuth WEB de Google (serverClientId). Vacío mientras no se configure. */
    val googleServerClientId: String? get() = BuildConfig.GOOGLE_SERVER_CLIENT_ID.trim().takeIf { it.endsWith(".apps.googleusercontent.com") }

    /** Páginas legales publicadas en el sitio (las mismas que firma el registro web). */
    fun legal(page: String) = "$apiBaseUrl/legal/$page.html"

    val appVersion: String get() = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    /** Modelo del teléfono, sin datos de la persona. */
    val deviceModel: String get() = "${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE}"

    const val CONTACT_EMAIL = "contacto@iscit.com.mx"
}

/** Interruptores de funciones aún no habilitadas (mismos que iOS). */
object FeatureFlags {
    /** «Apoya el desarrollo» con Google Play Billing (`TipStore`). Los productos se dan de alta en Play Console;
     *  mientras no existan, la pantalla avisa que no están disponibles. */
    const val SUPPORT_TIPS = true
    /** Botón "Escuchar" (voz). Oculto por decisión del usuario (15-dic). */
    const val SPEECH = false
    /** «Contribuir con mis señas». Necesita lisa.googleServerClientId en local.properties. */
    const val CONTRIBUTE = true
}
