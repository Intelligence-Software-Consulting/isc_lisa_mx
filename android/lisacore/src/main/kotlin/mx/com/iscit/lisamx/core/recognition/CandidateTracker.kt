package mx.com.iscit.lisamx.core.recognition

import mx.com.iscit.lisamx.core.inference.ModelOutput

/**
 * Las palabras más probables de los últimos instantes ("Quizá…"). Promedia las probabilidades de las
 * últimas `window` inferencias para que la lista no parpadee.
 */
class CandidateTracker(window: Int = 10) {
    data class Candidate(val index: Int, val probability: Float, val rank: Int)
    data class Rank(val rank: Int, val probability: Float)

    val window: Int = maxOf(1, window)
    private val recent = ArrayList<FloatArray>()
    val count: Int get() = recent.size

    fun ingest(output: ModelOutput) {
        if (output.probabilities.isEmpty()) return
        if (recent.isNotEmpty() && recent[0].size != output.probabilities.size) recent.clear()
        recent += output.probabilities
        while (recent.size > window) recent.removeAt(0)
    }

    fun reset() = recent.clear()

    val averaged: FloatArray
        get() {
            val n = recent.firstOrNull()?.size ?: return FloatArray(0)
            val acc = FloatArray(n)
            for (p in recent) for (i in 0 until n) acc[i] += p[i]
            val k = recent.size.toFloat()
            for (i in 0 until n) acc[i] /= k
            return acc
        }

    fun top(k: Int = 3): List<Candidate> {
        val avg = averaged
        return avg.indices.sortedWith(compareByDescending<Int> { avg[it] }.thenBy { it })
            .take(k).mapIndexed { r, i -> Candidate(i, avg[i], r + 1) }
    }

    fun rank(index: Int): Rank? {
        val avg = averaged
        if (index !in avg.indices) return null
        val p = avg[index]
        val better = avg.indices.count { avg[it] > p || (avg[it] == p && it < index) }
        return Rank(better + 1, p)
    }
}

/**
 * Modo «Practica una seña»: solo se verifica la palabra elegida, que es mucho más fácil para el
 * modelo actual que adivinar entre todas.
 */
class PracticeEvaluator(
    val target: Int,
    val acceptRank: Int = 3,
    val minCloseProbability: Float = 0.15f,
    val minPredictions: Int = 4,
    val maxPredictions: Int = 60,
    averageWindow: Int = 6,
) {
    sealed interface Verdict {
        data object Pending : Verdict
        data class Perfect(val probability: Float) : Verdict
        data class Close(val rank: Int, val probability: Float) : Verdict
        data class TryAgain(val bestRank: Int?) : Verdict
    }

    private val tracker = CandidateTracker(averageWindow)
    private var predictions = 0
    private var bestRank: Int? = null
    private var bestProbability = 0f
    private var finished = false

    val progress: Double get() = minOf(1.0, predictions.toDouble() / maxPredictions)

    fun ingest(output: ModelOutput): Verdict {
        if (finished) return Verdict.Pending
        tracker.ingest(output)
        predictions += 1
        if (predictions < minPredictions) return Verdict.Pending
        val r = tracker.rank(target) ?: return Verdict.Pending
        val b = bestRank
        if (b == null || r.rank < b || (r.rank == b && r.probability > bestProbability)) {
            bestRank = r.rank; bestProbability = r.probability
        }
        if (r.rank == 1) { finished = true; return Verdict.Perfect(r.probability) }
        if (predictions >= maxPredictions) {
            finished = true
            val best = bestRank
            if (best != null && best <= acceptRank && bestProbability >= minCloseProbability) {
                return Verdict.Close(best, bestProbability)
            }
            return Verdict.TryAgain(bestRank)
        }
        return Verdict.Pending
    }

    fun reset() {
        tracker.reset(); predictions = 0; bestRank = null; bestProbability = 0f; finished = false
    }
}
