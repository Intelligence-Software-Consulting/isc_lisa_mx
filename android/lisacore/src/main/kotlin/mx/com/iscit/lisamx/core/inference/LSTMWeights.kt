package mx.com.iscit.lisamx.core.inference

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mx.com.iscit.lisamx.core.contract.LisaJson
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class WeightsException(message: String) : Exception(message)

/**
 * Pesos de la LSTM 64-128 exportados por `ml/scripts/export_weights.py`
 * (float32 little-endian, fila mayor, compuertas de Keras en orden i, f, c, o).
 */
class LSTMWeights(manifestJson: String, weights: ByteArray, expectedSourceSha256: String? = null) {
    @Serializable
    data class Manifest(
        val format: String,
        @SerialName("model_id") val modelId: String,
        @SerialName("source_h5_sha256") val sourceH5Sha256: String,
        @SerialName("bn_epsilon") val bnEpsilon: Float,
        @SerialName("total_floats") val totalFloats: Int,
        @SerialName("weights_sha256") val weightsSha256: String,
        val tensors: List<Tensor>,
        /** `null`/"none" (coordenadas crudas, v46) o "window_norm_v2". */
        val preprocessing: String? = null,
    ) {
        @Serializable
        data class Tensor(val name: String, val shape: List<Int>, val offset: Int, val count: Int)
    }

    val manifest: Manifest = LisaJson.decodeFromString(Manifest.serializer(), manifestJson)
    private val tensors: Map<String, FloatArray>

    init {
        val m = manifest
        if (m.format != "lisa-weights-v1") throw WeightsException("formato no soportado: ${m.format}")
        if (expectedSourceSha256 != null && expectedSourceSha256 != m.sourceH5Sha256) {
            throw WeightsException("modelo equivocado: se esperaba $expectedSourceSha256, llegó ${m.sourceH5Sha256}")
        }
        if (weights.size != m.totalFloats * 4) throw WeightsException("tamaño ${weights.size}, se esperaban ${m.totalFloats * 4} bytes")
        val digest = sha256Hex(weights)
        if (digest != m.weightsSha256) throw WeightsException("el SHA-256 de los pesos no coincide con el manifiesto")

        val floats = FloatArray(m.totalFloats)
        ByteBuffer.wrap(weights).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
        val map = HashMap<String, FloatArray>()
        for (t in m.tensors) {
            val shape = EXPECTED_SHAPES[t.name]
            if (shape == null || shape != t.shape || t.count != shape.fold(1) { a, b -> a * b } || t.offset + t.count > floats.size) {
                throw WeightsException("tensor inválido: ${t.name}")
            }
            map[t.name] = floats.copyOfRange(t.offset, t.offset + t.count)
        }
        val missing = EXPECTED_SHAPES.keys - map.keys
        if (missing.isNotEmpty()) throw WeightsException("faltan tensores: ${missing.sorted().joinToString(",")}")
        tensors = map
    }

    operator fun get(name: String): FloatArray = tensors.getValue(name)

    companion object {
        /** Formas que espera el motor; cualquier diferencia es un error de empaquetado. */
        val EXPECTED_SHAPES: Map<String, List<Int>> = mapOf(
            "bn.gamma" to listOf(226), "bn.beta" to listOf(226), "bn.moving_mean" to listOf(226), "bn.moving_variance" to listOf(226),
            "lstm1.kernel" to listOf(226, 256), "lstm1.recurrent" to listOf(64, 256), "lstm1.bias" to listOf(256),
            "lstm2.kernel" to listOf(64, 512), "lstm2.recurrent" to listOf(128, 512), "lstm2.bias" to listOf(512),
            "dense1.kernel" to listOf(128, 64), "dense1.bias" to listOf(64),
            "dense2.kernel" to listOf(64, 32), "dense2.bias" to listOf(32),
            "dense3.kernel" to listOf(32, 150), "dense3.bias" to listOf(150),
        )

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
