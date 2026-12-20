package mx.com.iscit.lisamx.core.inference

import mx.com.iscit.lisamx.core.contract.ModelContract

/**
 * Política de decisión del contrato: acepta la clase c si p(c) > umbral (0.9), c es la moda de las
 * últimas 10 predicciones y c es también la predicción actual. No repite palabras consecutivas.
 */
class DecisionPolicy(
    val acceptThreshold: Float = 0.8f,
    val voteWindow: Int = 10,
    val dedupeConsecutive: Boolean = true,
    val maxVisibleTokens: Int = 5,
) {
    constructor(contract: ModelContract) : this(
        contract.decision.acceptThreshold.toFloat(), contract.decision.voteWindow,
        contract.decision.dedupeConsecutive, contract.decision.maxVisibleTokens,
    )

    sealed interface Outcome {
        data class Accepted(val index: Int, val probability: Float) : Outcome
        data class Repeated(val index: Int) : Outcome
        data object Pending : Outcome
    }

    private val recent = ArrayList<Int>()
    private val _tokens = ArrayList<Int>()
    val tokens: List<Int> get() = _tokens.toList()

    fun ingest(output: ModelOutput): Outcome {
        val top = output.top ?: return Outcome.Pending
        recent += top.index
        while (recent.size > voteWindow) recent.removeAt(0)
        if (!(top.probability > acceptThreshold && mode(recent) == top.index)) return Outcome.Pending
        if (dedupeConsecutive && _tokens.lastOrNull() == top.index) return Outcome.Repeated(top.index)
        _tokens += top.index
        while (_tokens.size > maxVisibleTokens) _tokens.removeAt(0)
        return Outcome.Accepted(top.index, top.probability)
    }

    fun reset(keepTokens: Boolean = true) {
        recent.clear()
        if (!keepTokens) _tokens.clear()
    }

    /** Moda; en empate gana la clase vista más recientemente (determinista). */
    private fun mode(xs: List<Int>): Int? {
        val counts = xs.groupingBy { it }.eachCount()
        val best = counts.values.maxOrNull() ?: 0
        return xs.asReversed().firstOrNull { counts[it] == best }
    }
}
