package mx.com.iscit.lisamx.core.contribution

import kotlinx.serialization.Serializable

// Tipos de la API de contribución (web/api). Contrato compartido: contracts/contribution_contract.v1.json.
// Los nombres de campo son los mismos que devuelve el servidor.

/** Reglas que devuelve `GET /api/app/session -> rules`. Si falta un campo, se usa el del contrato v1. */
@Serializable
data class ContributionRules(
    val minTakesPerLabel: Int = 3,
    val maxTakesPerLabel: Int = 3,
    val targetSignersPerLabel: Int = 10,
    val minDurationMs: Int = 800,
    val maxDurationMs: Int = 4000,
    /** Cuadros CON PUNTOS por segundo (ya no se graba video). */
    val minFps: Double = 15.0,
    val minValidFrameRatio: Double = 0.8,
    val consentVersion: String = "2026-12-23",
) {
    companion object { val V1 = ContributionRules() }
}

@Serializable
data class Contributor(
    val contributorCode: String,
    val ruta: String,
    val status: String,
    val consentVersion: String? = null,
    val needsConsent: Boolean? = null,
    val promoAllowed: Boolean? = null,
)

@Serializable
data class AppSession(val contributor: Contributor? = null, val rules: ContributionRules = ContributionRules.V1)

/** Qué puede hacer la persona según su registro. */
enum class ContributorStatus {
    NOT_REGISTERED, NEEDS_CONSENT, PENDING, SUPPORTER_ONLY, ACTIVE;

    companion object {
        fun of(c: Contributor?, rules: ContributionRules): ContributorStatus = when {
            c == null || c.status == "revoked" -> NOT_REGISTERED
            c.needsConsent == true || (c.consentVersion != null && c.consentVersion != rules.consentVersion) -> NEEDS_CONSENT
            c.status == "pending" -> PENDING
            c.ruta == "apoyo" || c.status == "supporter" -> SUPPORTER_ONLY
            else -> ACTIVE
        }
    }
}

@Serializable
data class Assignment(val label: String, val signers: Int, val myTakes: Int, val takesNeeded: Int)

@Serializable
data class AssignmentsResponse(val assignments: List<Assignment>, val minTakes: Int? = null)

@Serializable
enum class ClipKind {
    @kotlinx.serialization.SerialName("vocabulary") VOCABULARY,
    @kotlinx.serialization.SerialName("suggestion") SUGGESTION,
}

/** Cuerpo de `POST /api/app/uploads`. */
@Serializable
data class UploadRequest(
    val kind: ClipKind,
    val label: String? = null,
    val suggestionId: String? = null,
    val durationMs: Int,
    val fps: Double,
    val validFrameRatio: Double,
    val device: String,
    val appVersion: String,
    /** Tamaño de la imagen analizada y cámara: la proporción hace falta para normalizar al entrenar. */
    val imageWidth: Int? = null,
    val imageHeight: Int? = null,
    val camera: String? = null,
)

@Serializable
data class UploadTicket(
    val uploadId: String,
    val take: Int,
    /** Única URL de subida: el CSV de puntos. No existe URL de video. */
    val keypointsUrl: String,
    val expiresInSeconds: Int? = null,
)

@Serializable
data class LabelProgress(
    val signers: Int? = null,
    val communitySigners: Int? = null,
    val baselineSigners: Int? = null,
    val target: Int? = null,
    val pct: Int? = null,
    val totalTakes: Int? = null,
)

@Serializable
data class CommitResult(
    val status: String,
    val take: Int? = null,
    val myTakes: Int? = null,
    val labelComplete: Boolean? = null,
    val progress: LabelProgress? = null,
    /** Id del clip en el servidor (lo agrega la app; sirve para borrarlo después). */
    val uploadId: String? = null,
)

@Serializable
data class ContributedClip(
    val id: String,
    val kind: ClipKind,
    val label: String? = null,
    val suggestionId: String? = null,
    val take: Int? = null,
    val createdAt: String? = null,
)

@Serializable
data class ClipsResponse(val clips: List<ContributedClip>)

@Serializable
data class WordSuggestion(val id: String, val word: String, val status: String, val createdAt: String? = null) {
    val statusText: String
        get() = when (status) {
            "pending_takes" -> "Faltan tomas"
            "accepted" -> "Aceptada"
            "rejected" -> "No aceptada"
            else -> "En revisión"
        }
}

@Serializable
data class SuggestionsResponse(val suggestions: List<WordSuggestion>)

@Serializable
data class SuggestionCreated(val suggestionId: String, val minTakes: Int? = null)

@Serializable
data class RegistrationResult(val contributorCode: String, val ruta: String, val status: String)

@Serializable
data class VocabularyProgress(val labels: List<Row>, val target: Int? = null) {
    @Serializable
    data class Row(val label: String, val signers: Int, val target: Int)
}

/** Resumen de la contribución propia, calculado con `GET /api/app/clips`. */
data class ContributionSummary(
    val takesByLabel: Map<String, Int>,
    val takesBySuggestion: Map<String, Int>,
    val completeLabels: Int,
    val totalTakes: Int,
) {
    companion object {
        fun of(clips: List<ContributedClip>, minTakes: Int): ContributionSummary {
            val byLabel = HashMap<String, Int>(); val bySuggestion = HashMap<String, Int>()
            for (c in clips) when (c.kind) {
                ClipKind.VOCABULARY -> c.label?.takeIf { it.isNotEmpty() }?.let { byLabel[it] = (byLabel[it] ?: 0) + 1 }
                ClipKind.SUGGESTION -> c.suggestionId?.takeIf { it.isNotEmpty() }?.let { bySuggestion[it] = (bySuggestion[it] ?: 0) + 1 }
            }
            return ContributionSummary(byLabel, bySuggestion, byLabel.values.count { it >= minTakes }, clips.size)
        }
    }
}
