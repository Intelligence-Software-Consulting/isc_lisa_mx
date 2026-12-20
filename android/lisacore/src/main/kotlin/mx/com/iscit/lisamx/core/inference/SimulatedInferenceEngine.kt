package mx.com.iscit.lisamx.core.inference

/**
 * Motor SIMULADO: no mira los puntos, devuelve distribuciones programadas para probar la interfaz
 * sin el modelo real. La UI debe marcar sus resultados como "SIMULACIÓN".
 */
class SimulatedInferenceEngine(
    classCount: Int = 150,
    script: List<Int?> = listOf(7, 1, null, 20),
    callsPerScriptItem: Int = 10,
    private val simulatedLatency: Double = 0.012,
) : InferenceEngine {
    override val descriptor = EngineDescriptor(EngineDescriptor.Kind.SIMULATED, "simulado", classCount)
    private val script = script.ifEmpty { listOf(null) }
    private val callsPerItem = maxOf(1, callsPerScriptItem)
    private var cursor = 0
    private var callsOnCurrent = 0

    override suspend fun warmUp() {}

    @Synchronized
    private fun nextTarget(): Int? {
        val target = script[cursor % script.size]
        callsOnCurrent += 1
        if (callsOnCurrent >= callsPerItem) { callsOnCurrent = 0; cursor += 1 }
        return target
    }

    override suspend fun predict(input: ModelInput): ModelOutput {
        val n = descriptor.classCount
        val target = nextTarget()
        val probs = FloatArray(n)
        if (target != null && target < n) {
            val peak = 0.92f
            val rest = (1 - peak) / (n - 1)
            for (i in 0 until n) probs[i] = if (i == target) peak else rest
        } else {
            for (i in 0 until n) probs[i] = 1f / n
        }
        return ModelOutput(probs, simulatedLatency)
    }
}
