package mx.com.iscit.lisamx.platform.auth

import android.app.Activity
import android.content.Context
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mx.com.iscit.lisamx.ActivityTracker
import mx.com.iscit.lisamx.data.AppConfig
import org.json.JSONObject

/**
 * Sesión para contribuir. La app no tiene contraseñas propias: usa el ID token de Google
 * (la misma cuenta que el registro en lisa.iscit.com.mx) y lo manda a la API en `X-Lisa-Id-Token`.
 * En Android se usa Credential Manager con el ID de cliente WEB como `serverClientId`; la API lo
 * acepta como audiencia (`GOOGLE_ANDROID_CLIENT_ID`). Réplica de `AuthManager.swift` sin Apple.
 */
class AuthManager(context: Context, private val activities: ActivityTracker) {

    sealed class AuthFailure(message: String) : Exception(message) {
        class NotConfigured : AuthFailure("El inicio con Google aún no está configurado en esta versión.")
        class NoWindow : AuthFailure("No se pudo abrir la ventana de inicio de sesión.")
        class NoToken : AuthFailure("No recibimos la confirmación de tu cuenta. Intenta de nuevo.")
        class Cancelled : AuthFailure("Inicio de sesión cancelado.")
        class ReauthRequired : AuthFailure("Confirma tu cuenta para continuar.")
    }

    private val prefs = context.getSharedPreferences("lisa_auth", Context.MODE_PRIVATE)
    private val credentials = CredentialManager.create(context)
    private val refreshLock = Mutex()

    var isSignedIn by mutableStateOf(false)
        private set
    /** Nombre para precargar el registro (solo si la persona lo compartió con Google). */
    var displayName by mutableStateOf<String?>(null)
        private set
    var email by mutableStateOf<String?>(null)
        private set
    var isRestoring by mutableStateOf(true)
        private set
    /** La API rechazó el token o no se pudo renovar: hay que volver a entrar. */
    var needsReauth by mutableStateOf(false)

    /** El ID token de Google dura 1 h; solo se guarda en memoria. */
    private var token: Pair<String, Long>? = null

    val googleAvailable: Boolean get() = AppConfig.googleServerClientId != null

    // Restaurar: solo se recuerda que hubo sesión; el token se pide en silencio al usarlo.
    fun restore() {
        try {
            if (prefs.getString("provider", null) == "google" && googleAvailable) {
                isSignedIn = true
                displayName = prefs.getString("displayName", null)
                email = prefs.getString("email", null)
            }
        } finally {
            isRestoring = false
        }
    }

    /** Botón «Continuar con Google»: muestra siempre el selector de cuentas. */
    suspend fun signInWithGoogle(activity: Activity) {
        val clientId = AppConfig.googleServerClientId ?: throw AuthFailure.NotConfigured()
        val option = GetSignInWithGoogleOption.Builder(clientId).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        adopt(request(activity, request))
    }

    /** ID token vigente; si venció, intenta renovarlo sin preguntar con la cuenta ya autorizada. */
    suspend fun idToken(): String = refreshLock.withLock {
        token?.let { (value, exp) -> if (exp - System.currentTimeMillis() > 60_000) return@withLock value }
        if (!isSignedIn) { needsReauth = true; throw AuthFailure.ReauthRequired() }
        val clientId = AppConfig.googleServerClientId ?: throw AuthFailure.NotConfigured()
        val activity = activities.activity ?: run { needsReauth = true; throw AuthFailure.ReauthRequired() }
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(clientId)
            .setFilterByAuthorizedAccounts(true)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        try {
            adopt(request(activity, request))
        } catch (e: AuthFailure) {
            needsReauth = true
            throw AuthFailure.ReauthRequired()
        }
        token!!.first
    }

    suspend fun signOut() {
        runCatching { credentials.clearCredentialState(ClearCredentialStateRequest()) }
        clear()
    }

    private suspend fun request(activity: Activity, request: GetCredentialRequest): GoogleIdTokenCredential {
        val result = try {
            credentials.getCredential(activity, request)
        } catch (e: GetCredentialCancellationException) {
            throw AuthFailure.Cancelled()
        } catch (e: NoCredentialException) {
            throw AuthFailure.NoToken()
        } catch (e: GetCredentialException) {
            throw AuthFailure.NoToken()
        }
        val cred = result.credential
        if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            return GoogleIdTokenCredential.createFrom(cred.data)
        }
        throw AuthFailure.NoToken()
    }

    private fun adopt(c: GoogleIdTokenCredential) {
        val exp = expiryMs(c.idToken) ?: (System.currentTimeMillis() + 50 * 60_000)
        token = c.idToken to exp
        isSignedIn = true
        needsReauth = false
        displayName = c.displayName
        email = c.id
        prefs.edit().putString("provider", "google").putString("displayName", c.displayName).putString("email", c.id).apply()
    }

    private fun clear() {
        isSignedIn = false; displayName = null; email = null; token = null
        prefs.edit().clear().apply()
    }

    companion object {
        /** `exp` del JWT en milisegundos (sin verificar la firma: eso lo hace el servidor). */
        fun expiryMs(jwt: String): Long? = runCatching {
            val part = jwt.split('.')[1]
            val json = String(Base64.decode(part, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
            (JSONObject(json).getDouble("exp") * 1000).toLong()
        }.getOrNull()
    }
}
