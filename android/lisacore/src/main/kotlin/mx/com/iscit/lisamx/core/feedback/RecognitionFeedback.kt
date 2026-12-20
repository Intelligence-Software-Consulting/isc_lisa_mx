package mx.com.iscit.lisamx.core.feedback

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import mx.com.iscit.lisamx.core.contribution.ContributionException
import mx.com.iscit.lisamx.core.contribution.HttpRequest
import mx.com.iscit.lisamx.core.contribution.HttpTransport
import mx.com.iscit.lisamx.core.contribution.UrlConnectionTransport

/**
 * Calificación de una frase reconocida: al terminarla, la persona marca cada palabra como acertada (✓)
 * o no (✗). Opcional y anónima: solo viajan el id de la palabra, si acertó, la versión del modelo y la
 * plataforma. Nunca imagen, puntos ni cuenta. Réplica de `ios/LisaCore/.../Feedback/RecognitionFeedback.swift`.
 * Contrato: `POST /api/feedback` (web/api/src/functions/feedback.js).
 */
data class RecognitionFeedback(
    val modelId: String,
    val platform: String = "android",
    val appVersion: String,
    val items: List<Item>,
) {
    data class Item(val label: String, val correct: Boolean)

    fun toJson(): String = buildJsonObject {
        put("modelId", modelId)
        put("platform", platform)
        put("appVersion", appVersion)
        putJsonArray("items") {
            items.forEach { addJsonObject { put("label", it.label); put("correct", JsonPrimitive(it.correct)) } }
        }
    }.toString()
}

/** Palabras de una frase y lo que la persona marcó en cada una. Inmutable: cada marca devuelve una copia. */
data class FeedbackDraft(val words: List<Word>) {
    enum class Mark { UNMARKED, CORRECT, WRONG }

    /** `id` = posición en la frase (la misma palabra puede salir dos veces). */
    data class Word(val id: Int, val label: String, val displayName: String, val mark: Mark = Mark.UNMARKED)

    /** Tocar de nuevo la misma marca la quita. */
    fun mark(wordId: Int, mark: Mark): FeedbackDraft =
        copy(words = words.map { if (it.id == wordId) it.copy(mark = if (it.mark == mark) Mark.UNMARKED else mark) else it })

    val markedCount: Int get() = words.count { it.mark != Mark.UNMARKED }

    /** Solo las palabras marcadas; `null` si no marcó ninguna (no se envía nada). */
    fun feedback(modelId: String, appVersion: String, platform: String = "android"): RecognitionFeedback? {
        val items = words.mapNotNull {
            when (it.mark) {
                Mark.UNMARKED -> null
                Mark.CORRECT -> RecognitionFeedback.Item(it.label, true)
                Mark.WRONG -> RecognitionFeedback.Item(it.label, false)
            }
        }
        return if (items.isEmpty()) null else RecognitionFeedback(modelId, platform, appVersion, items.take(30))
    }

    companion object {
        /** `labels` = pares (id de etiqueta, texto mostrado) en el orden de la frase. */
        fun of(labels: List<Pair<String, String>>) =
            FeedbackDraft(labels.mapIndexed { i, (id, text) -> Word(i, id, text) })
    }
}

/** Envía calificaciones sin cuenta ni token. */
class FeedbackClient(private val baseUrl: String, private val transport: HttpTransport = UrlConnectionTransport) {
    suspend fun send(feedback: RecognitionFeedback) {
        val r = transport.send(HttpRequest("POST", baseUrl.trimEnd('/') + "/api/feedback",
            mapOf("Content-Type" to "application/json"), feedback.toJson().toByteArray(Charsets.UTF_8), timeoutMs = 20_000))
        if (r.status !in 200..299) throw ContributionException.Transient("No se pudo enviar la calificación (${r.status}).")
    }
}
