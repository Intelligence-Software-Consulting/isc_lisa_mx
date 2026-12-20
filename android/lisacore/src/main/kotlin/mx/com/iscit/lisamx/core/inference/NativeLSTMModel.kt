package mx.com.iscit.lisamx.core.inference

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Paso hacia adelante de la LSTM 64-128, idéntico a Keras 2.13:
 * BatchNorm (inferencia) → LSTM(64, secuencia) → LSTM(128) → Dense64 relu → Dense32 relu → Dense150 softmax.
 * Réplica de `ios/LisaCore/.../Inference/NativeLSTMModel.swift`. Es inmutable y segura entre hilos.
 */
class NativeLSTMModel(w: LSTMWeights) {
    companion object {
        const val FRAMES = 30
        const val FEATURES = 226
        const val CLASSES = 150

        internal fun dense(x: FloatArray, kernel: FloatArray, bias: FloatArray, outDim: Int): FloatArray {
            val y = bias.copyOf()
            for (i in x.indices) {
                val xi = x[i]
                if (xi == 0f) continue
                val row = i * outDim
                for (j in 0 until outDim) y[j] += xi * kernel[row + j]
            }
            return y
        }

        internal fun lstm(
            x: FloatArray, steps: Int, inDim: Int, units: Int,
            kernel: FloatArray, recurrent: FloatArray, bias: FloatArray, returnSequences: Boolean,
        ): FloatArray {
            val g = 4 * units
            val h = FloatArray(units)
            val c = FloatArray(units)
            val out = if (returnSequences) FloatArray(steps * units) else null
            val z = FloatArray(g)
            for (t in 0 until steps) {
                System.arraycopy(bias, 0, z, 0, g)
                val xo = t * inDim
                for (i in 0 until inDim) {
                    val xi = x[xo + i]
                    if (xi == 0f) continue
                    val row = i * g
                    for (j in 0 until g) z[j] += xi * kernel[row + j]
                }
                for (i in 0 until units) {
                    val hi = h[i]
                    if (hi == 0f) continue
                    val row = i * g
                    for (j in 0 until g) z[j] += hi * recurrent[row + j]
                }
                // Compuertas de Keras: i, f, c, o
                for (u in 0 until units) {
                    val ig = sigmoid(z[u])
                    val fg = sigmoid(z[units + u])
                    val cc = tanh(z[2 * units + u])
                    val og = sigmoid(z[3 * units + u])
                    c[u] = fg * c[u] + ig * cc
                    h[u] = og * tanh(c[u])
                }
                out?.let { System.arraycopy(h, 0, it, t * units, units) }
            }
            return out ?: h
        }

        private fun sigmoid(v: Float): Float = 1f / (1f + exp(-v))

        internal fun softmax(z: FloatArray): FloatArray {
            val m = z.max()
            val e = FloatArray(z.size) { exp(z[it] - m) }
            val s = e.sum()
            for (i in e.indices) e[i] /= s
            return e
        }
    }

    // BatchNorm plegado en escala y desplazamiento: y = x * scale + shift
    private val bnScale = FloatArray(FEATURES)
    private val bnShift = FloatArray(FEATURES)
    private val l1k = w["lstm1.kernel"]; private val l1r = w["lstm1.recurrent"]; private val l1b = w["lstm1.bias"]
    private val l2k = w["lstm2.kernel"]; private val l2r = w["lstm2.recurrent"]; private val l2b = w["lstm2.bias"]
    private val d1k = w["dense1.kernel"]; private val d1b = w["dense1.bias"]
    private val d2k = w["dense2.kernel"]; private val d2b = w["dense2.bias"]
    private val d3k = w["dense3.kernel"]; private val d3b = w["dense3.bias"]

    init {
        val eps = w.manifest.bnEpsilon
        val gamma = w["bn.gamma"]; val beta = w["bn.beta"]; val mean = w["bn.moving_mean"]; val variance = w["bn.moving_variance"]
        for (i in 0 until FEATURES) {
            bnScale[i] = gamma[i] / sqrt(variance[i] + eps)
            bnShift[i] = beta[i] - mean[i] * bnScale[i]
        }
    }

    /** @param input 30 × 226 valores, del más antiguo al más reciente. @return 150 probabilidades. */
    fun predict(input: FloatArray): FloatArray {
        require(input.size == FRAMES * FEATURES) { "entrada de ${input.size} valores" }
        val x = input.copyOf()
        for (t in 0 until FRAMES) {
            val o = t * FEATURES
            for (i in 0 until FEATURES) x[o + i] = x[o + i] * bnScale[i] + bnShift[i]
        }
        val seq1 = lstm(x, FRAMES, FEATURES, 64, l1k, l1r, l1b, returnSequences = true)
        val h2 = lstm(seq1, FRAMES, 64, 128, l2k, l2r, l2b, returnSequences = false)
        val a1 = dense(h2, d1k, d1b, 64).also { for (i in it.indices) if (it[i] < 0f) it[i] = 0f }
        val a2 = dense(a1, d2k, d2b, 32).also { for (i in it.indices) if (it[i] < 0f) it[i] = 0f }
        return softmax(dense(a2, d3k, d3b, CLASSES))
    }
}

/** Motor real en el dispositivo: sin red, sin TensorFlow, verificable valor por valor contra Keras. */
class NativeLSTMEngine(weights: LSTMWeights) : InferenceEngine {
    private val model = NativeLSTMModel(weights)
    private val preprocessing = WindowNormalization.Kind.fromManifest(weights.manifest.preprocessing)
    private val mutex = Mutex()
    override val descriptor = EngineDescriptor(EngineDescriptor.Kind.NATIVE, weights.manifest.modelId, NativeLSTMModel.CLASSES)

    override suspend fun warmUp() {
        withContext(Dispatchers.Default) { model.predict(FloatArray(NativeLSTMModel.FRAMES * NativeLSTMModel.FEATURES)) }
    }

    override suspend fun predict(input: ModelInput): ModelOutput = mutex.withLock {
        withContext(Dispatchers.Default) {
            if (input.frames != NativeLSTMModel.FRAMES || input.features != NativeLSTMModel.FEATURES) {
                throw InferenceException("forma de entrada ${input.frames}×${input.features}")
            }
            val start = System.nanoTime()
            val values = WindowNormalization.apply(preprocessing, input.values, input.imageAspect)
            val probs = model.predict(values)
            ModelOutput(probs, (System.nanoTime() - start) / 1e9)
        }
    }
}
