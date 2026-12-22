package mx.com.iscit.lisamx.core.inference

import mx.com.iscit.lisamx.core.contract.ModelContract

/**
 * Política de decisión (contrato §8), versión «racha estable» del 22-dic-2026. Port de iOS
 * `LisaCore.DecisionPolicy`.
 *
 * Las ventanas de transición (manos subiendo o bajando) contienen media seña y el modelo las
 * clasificaba con mucha seguridad como OTRA palabra; la regla anterior (moda de 10) las aceptaba.
 *
 * 1. **Racha estable:** se acepta c cuando es la primera con p ≥ umbral en ventanas consecutivas
 *    durante al menos [minRunSeconds] (0.45 s).
 * 2. **Cierre del episodio** ([endEpisode], al bajar las manos): si no se aceptó nada, gana la clase con
 *    más evidencia segura si tiene ≥ [minEpisodeVotes] ventanas y supera a la segunda por [episodeMargin].
 * 3. No repite palabras consecutivas y guarda como mucho [maxVisibleTokens].
 */
class DecisionPolicy(
    val acceptThreshold: Float = 0.9f,
    val minRunSeconds: Double = 0.45,
    val minEpisodeVotes: Int = 3,
    val episodeMargin: Float = 1.5f,
    val dedupeConsecutive: Boolean = true,
    val maxVisibleTokens: Int = 5,
) {
    constructor(contract: ModelContract) : this(
        acceptThreshold = contract.decision.acceptThreshold.toFloat(),
        minRunSeconds = contract.decision.minRunSeconds ?: 0.45,
        minEpisodeVotes = contract.decision.minEpisodeVotes ?: 3,
        episodeMargin = (contract.decision.episodeMargin ?: 1.5).toFloat(),
        dedupeConsecutive = contract.decision.dedupeConsecutive,
        maxVisibleTokens = contract.decision.maxVisibleTokens,
    )

    sealed interface Outcome {
        data class Accepted(val index: Int, val probability: Float) : Outcome
        data class Repeated(val index: Int) : Outcome
        data object Pending : Outcome
        /** Terminó el episodio sin una palabra clara (solo lo devuelve [endEpisode]). */
        data object Uncertain : Outcome
    }

    companion object {
        /** Tiempo entre ventanas cuando no se conoce el reloj (2 cuadros a 30 FPS). */
        const val NOMINAL_WINDOW_INTERVAL = 2.0 / 30.0
        /** Ventanas mínimas de un episodio para avisar «no pude reconocer» al cerrarlo (≈0.5 s). */
        const val MIN_EPISODE_INFERENCES_FOR_UNCERTAIN = 8
    }

    private val _tokens = ArrayList<Int>()
    val tokens: List<Int> get() = _tokens.toList()

    private var runClass: Int? = null
    private var runStart = 0.0
    private var runAccepted = false
    private val episodeScore = HashMap<Int, Float>()
    private val episodeVotes = HashMap<Int, Int>()
    private var episodeAccepted = false
    private var episodeInferences = 0
    private var syntheticClock = 0.0

    /** @param time reloj de la ventana (s). Sin reloj se asume una ventana cada 2 cuadros a 30 FPS. */
    fun ingest(output: ModelOutput, time: Double? = null): Outcome {
        val t = time ?: run { syntheticClock += NOMINAL_WINDOW_INTERVAL; syntheticClock }
        episodeInferences += 1
        val top = output.top
        if (top == null || top.probability < acceptThreshold) {
            runClass = null; runAccepted = false
            return Outcome.Pending
        }
        episodeScore[top.index] = (episodeScore[top.index] ?: 0f) + top.probability
        episodeVotes[top.index] = (episodeVotes[top.index] ?: 0) + 1

        if (runClass != top.index) { runClass = top.index; runStart = t; runAccepted = false }
        val duration = t - runStart + NOMINAL_WINDOW_INTERVAL
        if (runAccepted || duration < minRunSeconds) return Outcome.Pending
        runAccepted = true
        episodeAccepted = true
        return commit(top.index, top.probability)
    }

    /** Se llama al bajar las manos o perder a la persona. */
    fun endEpisode(): Outcome {
        try {
            if (episodeAccepted) return Outcome.Pending
            if (episodeVotes.isEmpty()) {
                return if (episodeInferences >= MIN_EPISODE_INFERENCES_FOR_UNCERTAIN) Outcome.Uncertain else Outcome.Pending
            }
            val ranked = episodeScore.entries.sortedWith(compareByDescending<Map.Entry<Int, Float>> { it.value }.thenBy { it.key })
            val best = ranked.first()
            if ((episodeVotes[best.key] ?: 0) < minEpisodeVotes) return Outcome.Uncertain
            val second = ranked.getOrNull(1)?.value ?: 0f
            if (best.value < second * episodeMargin) return Outcome.Uncertain
            return commit(best.key, best.value / (episodeVotes[best.key] ?: 1))
        } finally {
            clearEpisode()
        }
    }

    private fun commit(index: Int, p: Float): Outcome {
        if (dedupeConsecutive && _tokens.lastOrNull() == index) return Outcome.Repeated(index)
        _tokens += index
        while (_tokens.size > maxVisibleTokens) _tokens.removeAt(0)
        return Outcome.Accepted(index, p)
    }

    private fun clearEpisode() {
        episodeScore.clear(); episodeVotes.clear(); episodeAccepted = false; episodeInferences = 0
        runClass = null; runAccepted = false
    }

    fun reset(keepTokens: Boolean = true) {
        clearEpisode()
        if (!keepTokens) _tokens.clear()
    }
}
