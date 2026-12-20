package mx.com.iscit.lisamx.core.contribution

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import mx.com.iscit.lisamx.core.contract.LisaJson
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

/** Errores de la API de contribución con el mensaje que conviene mostrar. */
sealed class ContributionException(message: String) : Exception(message) {
    /** 401: falta sesión o expiró. Hay que volver a entrar. */
    class Unauthorized(message: String) : ContributionException(message)
    /** 428: cambió la versión del consentimiento. */
    class ConsentRequired(message: String) : ContributionException(message)
    /** 403: cuenta en revisión o registro solo de apoyo. */
    class Forbidden(message: String) : ContributionException(message)
    /** 400/404/409…: la solicitud no se puede repetir tal cual. */
    class Rejected(val status: Int, message: String) : ContributionException(message)
    /** 5xx, sin red o tiempo agotado: se puede reintentar. */
    class Transient(message: String) : ContributionException(message)
    class InvalidResponse : ContributionException("Respuesta inesperada del servidor. Intenta más tarde.")

    /** Vale la pena reintentar más tarde sin cambiar nada. */
    val isRetryable: Boolean get() = this is Transient || this is Unauthorized
}

data class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    val bodyFile: File? = null,
    val timeoutMs: Int = 30_000,
)

data class HttpResponse(val status: Int, val headers: Map<String, String>, val body: ByteArray, val finalUrl: String) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/** Transporte HTTP inyectable (HttpURLConnection en la app, falso en las pruebas). */
fun interface HttpTransport {
    @Throws(IOException::class)
    suspend fun send(request: HttpRequest): HttpResponse
}

/** Transporte real con `HttpURLConnection` (disponible en Android y en la JVM, sin dependencias). */
object UrlConnectionTransport : HttpTransport {
    override suspend fun send(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        val conn = URI(request.url).toURL().openConnection() as HttpURLConnection
        try {
            conn.requestMethod = request.method
            conn.connectTimeout = request.timeoutMs
            conn.readTimeout = request.timeoutMs
            conn.instanceFollowRedirects = true
            request.headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            val payload = request.body
            val file = request.bodyFile
            if (payload != null || file != null) {
                conn.doOutput = true
                val length = payload?.size?.toLong() ?: file!!.length()
                conn.setFixedLengthStreamingMode(length)
                conn.outputStream.use { out ->
                    if (payload != null) out.write(payload) else file!!.inputStream().use { it.copyTo(out) }
                }
            }
            val status = conn.responseCode
            val stream = if (status >= 400) conn.errorStream else conn.inputStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val headers = conn.headerFields.filterKeys { it != null }.mapValues { it.value.joinToString(",") }
            HttpResponse(status, headers, bytes, conn.url.toString())
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Cliente de `web/api` para la app. Manda el ID token de Google en `X-Lisa-Id-Token`
 * (Static Web Apps reserva `Authorization`). Réplica de `ContributionClient.swift`.
 */
class ContributionClient(
    baseUrl: String,
    private val transport: HttpTransport = UrlConnectionTransport,
    private val token: suspend () -> String,
) {
    val baseUrl: String = baseUrl.trimEnd('/')

    // Endpoints (contracts/contribution_contract.v1.json -> endpoints)
    suspend fun session(): AppSession = call("GET", "api/app/session", AppSession.serializer())

    suspend fun register(body: RegistrationBody): RegistrationResult =
        call("POST", "api/app/register", RegistrationResult.serializer(), body = encode(RegistrationBody.serializer(), body))

    suspend fun assignments(limit: Int = 10): AssignmentsResponse =
        call("GET", "api/app/assignments", AssignmentsResponse.serializer(), query = mapOf("limit" to limit.toString()))

    suspend fun startUpload(r: UploadRequest): UploadTicket =
        call("POST", "api/app/uploads", UploadTicket.serializer(), body = encode(UploadRequest.serializer(), r))

    suspend fun commit(uploadId: String): CommitResult =
        call("POST", "api/app/uploads/${pathSafe(uploadId)}/commit", CommitResult.serializer(), body = "{}".toByteArray())

    suspend fun clips(): List<ContributedClip> = call("GET", "api/app/clips", ClipsResponse.serializer()).clips

    suspend fun deleteClip(id: String) { call("DELETE", "api/app/clips/${pathSafe(id)}", JsonObject.serializer()) }

    suspend fun suggestions(): List<WordSuggestion> = call("GET", "api/app/suggestions", SuggestionsResponse.serializer()).suggestions

    suspend fun suggest(word: String, meaning: String, region: String): SuggestionCreated =
        call("POST", "api/app/suggestions", SuggestionCreated.serializer(),
            body = encode(MapSerializer(String.serializer(), String.serializer()), mapOf("word" to word, "meaning" to meaning, "region" to region)))

    /** Retira la participación: borra clips, conteo y registro. */
    suspend fun revoke() { call("DELETE", "api/app/me", JsonObject.serializer()) }

    /** Avance público agregado (no necesita sesión). */
    suspend fun progress(): VocabularyProgress = call("GET", "api/vocabulary/progress", VocabularyProgress.serializer(), authenticated = false)

    /** Catálogo público del vocabulario (no necesita sesión). */
    suspend fun catalog(): VocabularyCatalog = call("GET", "api/vocabulary/catalog", VocabularyCatalog.serializer(), authenticated = false)

    /** Sube el CSV a la URL SAS de Blob Storage que dio `startUpload` (válida 15 min). */
    suspend fun putBlob(file: File, url: String, contentType: String) {
        if (!url.startsWith("https://")) throw ContributionException.InvalidResponse()
        val response = try {
            transport.send(HttpRequest("PUT", url, mapOf("x-ms-blob-type" to "BlockBlob", "Content-Type" to contentType),
                bodyFile = file, timeoutMs = 120_000))
        } catch (e: ContributionException) { throw e } catch (e: Exception) {
            throw ContributionException.Transient("Sin conexión. La toma se enviará cuando vuelva la red.")
        }
        if (response.status !in 200..299) {
            // 403 = SAS vencido; se pide uno nuevo en el siguiente intento.
            throw ContributionException.Transient("No se pudo subir la toma (${response.status}). Se reintentará.")
        }
    }

    // HTTP

    private fun <B> encode(serializer: KSerializer<B>, body: B): ByteArray = LisaJson.encodeToString(serializer, body).toByteArray()

    internal fun buildRequest(method: String, path: String, query: Map<String, String>, body: ByteArray?, idToken: String?): HttpRequest {
        val q = if (query.isEmpty()) "" else "?" + query.toSortedMap().entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        val headers = linkedMapOf("Accept" to "application/json")
        if (idToken != null) headers["X-Lisa-Id-Token"] = idToken
        if (body != null) headers["Content-Type"] = "application/json"
        return HttpRequest(method, "$baseUrl/$path$q", headers, body)
    }

    private suspend fun <T> call(
        method: String, path: String, serializer: KSerializer<T>,
        query: Map<String, String> = emptyMap(), body: ByteArray? = null, authenticated: Boolean = true,
    ): T {
        val idToken = if (authenticated) token() else null
        val response = try {
            transport.send(buildRequest(method, path, query, body, idToken))
        } catch (e: ContributionException) { throw e } catch (e: Exception) {
            throw ContributionException.Transient("Sin conexión. Revisa tu red e intenta de nuevo.")
        }
        check(response)
        return try {
            LisaJson.decodeFromString(serializer, response.body.decodeToString())
        } catch (e: Exception) {
            throw ContributionException.InvalidResponse()
        }
    }

    companion object {
        fun pathSafe(s: String): String = buildString {
            for (ch in s) {
                if (ch.isLetterOrDigit() && ch.code < 128 || ch == '-' || ch == '_') append(ch)
                else ch.toString().toByteArray().forEach { append("%%%02X".format(it)) }
            }
        }

        /**
         * Traduce el estado HTTP. El sitio redirige los 401 a /registro.html; si llega HTML en lugar
         * de JSON también es falta de sesión.
         */
        fun check(r: HttpResponse) {
            val type = r.header("Content-Type").orEmpty().lowercase()
            if (type.contains("text/html") || r.finalUrl.substringBefore('?').endsWith("registro.html")) {
                throw ContributionException.Unauthorized("Tu sesión expiró. Vuelve a entrar.")
            }
            if (r.status in 200..299) return
            val message = runCatching {
                (LisaJson.parseToJsonElement(r.body.decodeToString()).jsonObject["error"] as? JsonPrimitive)?.contentOrNull
            }.getOrNull()
            throw when (r.status) {
                401 -> ContributionException.Unauthorized(message ?: "Inicia sesión para continuar.")
                428 -> ContributionException.ConsentRequired(message ?: "Revisa y acepta la nueva versión del consentimiento.")
                403 -> ContributionException.Forbidden(message ?: "Tu cuenta todavía no puede grabar.")
                408, 429 -> ContributionException.Transient(message ?: "El servidor no respondió. Intenta más tarde.")
                in 500..599 -> ContributionException.Transient(message ?: "El servidor no respondió. Intenta más tarde.")
                else -> ContributionException.Rejected(r.status, message ?: "No se pudo completar (${r.status}).")
            }
        }
    }
}
