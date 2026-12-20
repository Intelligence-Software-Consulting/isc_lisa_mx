package mx.com.iscit.lisamx.core.contribution

import kotlinx.serialization.Serializable
import java.text.Collator
import java.util.Locale

/**
 * Catálogo público (`GET /api/vocabulary/catalog`): palabras del modelo base más las que la comunidad
 * propuso y el equipo aceptó. Crece con el tiempo: la app nunca fija un número de palabras.
 */
@Serializable
data class VocabularyCatalog(val updatedAt: String? = null, val total: Int, val words: List<Word>) {
    @Serializable
    data class Word(
        val id: String,
        val word: String,
        /** "base" (conjunto original) o "community" (propuesta aceptada). */
        val source: String,
        val signers: Int,
        val target: Int,
        val addedAt: String? = null,
    )
}

/** Una palabra tal como se muestra en Vocabulario. */
data class VocabularyEntry(
    val id: String,
    val displayName: String,
    val status: Status,
    val isCommunity: Boolean,
    val signers: Int?,
    val target: Int?,
) {
    enum class Status {
        /** El modelo instalado en este teléfono la reconoce. */
        RECOGNIZED,
        /** Aceptada de la comunidad: se están juntando tomas; la reconocerá un modelo futuro. */
        LEARNING,
    }

    /** Avance hacia la meta de signantes (0..1), si el servidor lo informó. */
    val progress: Double?
        get() = if (signers != null && target != null && target > 0) minOf(1.0, signers.toDouble() / target) else null
}

object VocabularyMerge {
    private val collator: Collator = Collator.getInstance(Locale.forLanguageTag("es-MX")).apply { strength = Collator.PRIMARY }

    /**
     * Une las etiquetas del modelo instalado con el catálogo del servidor (si se pudo leer).
     * "Reconoce" depende SOLO del modelo del teléfono.
     */
    fun entries(modelLabels: List<String>, catalog: VocabularyCatalog?): List<VocabularyEntry> {
        val remote = catalog?.words.orEmpty().associateBy { it.id }
        val model = modelLabels.toSet()
        val out = modelLabels.map { id ->
            val w = remote[id]
            VocabularyEntry(id, w?.word ?: id.replace('_', ' '), VocabularyEntry.Status.RECOGNIZED,
                w?.source == "community", w?.signers, w?.target)
        }.toMutableList()
        for (w in catalog?.words.orEmpty()) {
            if (w.id in model) continue
            out += VocabularyEntry(w.id, w.word, VocabularyEntry.Status.LEARNING, w.source == "community", w.signers, w.target)
        }
        return out.sortedWith { a, b -> collator.compare(a.displayName, b.displayName) }
    }
}
