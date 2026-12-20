package mx.com.iscit.lisamx.core.inference

class InferenceException(message: String) : Exception(message)

/**
 * Entrada del modelo: 30 × 226 float32, del cuadro más antiguo al más reciente.
 * @param imageAspect alto/ancho de la imagen (9/16 horizontal, 16/9 vertical); solo lo usan los
 *   modelos con normalización por ventana.
 */
class ModelInput(
    val values: FloatArray,
    val frames: Int = 30,
    val features: Int = KeypointLayout.FEATURES_PER_FRAME,
    val imageAspect: Float = 9f / 16f,
) {
    init {
        if (values.size != frames * features) throw InferenceException("entrada de ${values.size} valores, se esperaban ${frames * features}")
    }

    fun withImageAspect(aspect: Float) = ModelInput(values, frames, features, aspect)
}

/** Salida cruda: probabilidades softmax en el orden de `labels.v1.json`. */
class ModelOutput(val probabilities: FloatArray, val latencySeconds: Double) {
    data class Top(val index: Int, val probability: Float)

    val top: Top?
        get() {
            if (probabilities.isEmpty()) return null
            var best = 0
            for (i in 1 until probabilities.size) if (probabilities[i] > probabilities[best]) best = i
            return Top(best, probabilities[best])
        }
}

data class EngineDescriptor(val kind: Kind, val modelId: String, val classCount: Int) {
    enum class Kind { SIMULATED, NATIVE }
}

/** Frontera única entre la app y cualquier motor. */
interface InferenceEngine {
    val descriptor: EngineDescriptor
    suspend fun warmUp()
    suspend fun predict(input: ModelInput): ModelOutput
}
