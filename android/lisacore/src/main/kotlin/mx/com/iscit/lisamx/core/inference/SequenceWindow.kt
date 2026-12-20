package mx.com.iscit.lisamx.core.inference

import mx.com.iscit.lisamx.core.contract.ModelContract
import kotlin.math.abs

/**
 * Ventana deslizante de 30 cuadros en orden `oldest_first`, con la regla de admisión y los reinicios
 * por ausencia prolongada. Si `resampleFps` no es `null`, la ventana se arma por TIEMPO: cuando el
 * teléfono procesa menos cuadros por segundo que el entrenamiento, se toman los cuadros del último
 * segundo y se remuestrean (vecino más cercano). A 30 FPS reales el resultado es idéntico.
 */
class SequenceWindow(
    val capacity: Int = 30,
    val stride: Int = 2,
    val resetAfterNoHands: Int = 15,
    val resetAfterNoPose: Int = 15,
    val resampleFps: Double? = null,
) {
    constructor(contract: ModelContract) : this(
        capacity = contract.sequence.windowFrames,
        stride = contract.sequence.inferenceStrideFrames,
        resetAfterNoHands = contract.sequence.resetRules.noHandsFrames,
        resetAfterNoPose = contract.sequence.resetRules.noPoseFrames,
        resampleFps = if (contract.sequence.resampleToTargetFps == true) contract.sequence.targetFps else null,
    )

    enum class PushResult { ACCEPTED, REJECTED, RESET, READY_FOR_INFERENCE }

    private val frames = ArrayDeque<KeypointFrame>()
    private var framesSinceLastEmit = 0
    private var consecutiveNoHands = 0
    private var consecutiveNoPose = 0
    private var emittedOnce = false

    private val minFramesForResample get() = maxOf(2, capacity / 3)
    private val windowDuration: Double? get() = resampleFps?.let { (capacity - 1) / it }
    private val span: Double get() = (frames.lastOrNull()?.timestamp ?: 0.0) - (frames.firstOrNull()?.timestamp ?: 0.0)
    private val maxBuffered get() = if (resampleFps == null) capacity else capacity * 3

    val count: Int get() = frames.size

    val isFull: Boolean
        get() {
            if (frames.size >= capacity) return true
            val d = windowDuration ?: return false
            return frames.size >= minFramesForResample && span >= d - 0.5 / (resampleFps ?: 30.0)
        }

    val fillFraction: Double
        get() {
            val byCount = minOf(frames.size, capacity).toDouble() / capacity
            val d = windowDuration
            if (d == null || d <= 0) return byCount
            return minOf(1.0, maxOf(byCount, span / d))
        }

    /** Agrega un cuadro. Un cuadro no admisible no se agrega ni se rellena. */
    fun push(frame: KeypointFrame): PushResult {
        consecutiveNoPose = if (frame.hasPose) 0 else consecutiveNoPose + 1
        consecutiveNoHands = if (frame.hasLeftHand || frame.hasRightHand) 0 else consecutiveNoHands + 1

        if (consecutiveNoPose >= resetAfterNoPose || consecutiveNoHands >= resetAfterNoHands) {
            val hadFrames = frames.isNotEmpty()
            reset()
            return if (hadFrames) PushResult.RESET else PushResult.REJECTED
        }
        if (!frame.isAdmissible) return PushResult.REJECTED

        frames.addLast(frame)
        while (frames.size > maxBuffered) frames.removeFirst()
        windowDuration?.let { d ->
            val cutoff = frame.timestamp - d - 1.0 / (resampleFps ?: 30.0)
            while (frames.size > capacity && frames.first().timestamp < cutoff) frames.removeFirst()
        }
        if (!isFull) return PushResult.ACCEPTED

        // Primera vez llena: inferir de inmediato. Después, cada `stride` cuadros admitidos.
        if (!emittedOnce) {
            emittedOnce = true
            framesSinceLastEmit = 0
            return PushResult.READY_FOR_INFERENCE
        }
        framesSinceLastEmit += 1
        if (framesSinceLastEmit >= stride) {
            framesSinceLastEmit = 0
            return PushResult.READY_FOR_INFERENCE
        }
        return PushResult.ACCEPTED
    }

    fun reset() {
        frames.clear()
        framesSinceLastEmit = 0
        emittedOnce = false
        consecutiveNoHands = 0
        consecutiveNoPose = 0
    }

    /** Tensor plano [30 × 226] del más antiguo al más reciente. */
    fun tensor(): FloatArray? {
        if (!isFull) return null
        val sel = selectedFrames()
        val n = KeypointLayout.FEATURES_PER_FRAME
        val out = FloatArray(sel.size * n)
        sel.forEachIndexed { k, f -> System.arraycopy(f.values, 0, out, k * n, n) }
        return out
    }

    /** Los `capacity` cuadros que van al modelo (ver la documentación de la clase). */
    fun selectedFrames(): List<KeypointFrame> {
        val lastN = frames.toList().takeLast(capacity)
        val d = windowDuration; val fps = resampleFps; val end = frames.lastOrNull()?.timestamp
        if (d == null || fps == null || end == null) return lastN
        if (lastN.size == capacity && (lastN.last().timestamp - lastN.first().timestamp) <= d + 1.5 / fps) return lastN
        val start = end - d
        val all = frames.toList()
        val out = ArrayList<KeypointFrame>(capacity)
        var j = 0
        for (k in 0 until capacity) {
            val t = start + k / fps
            while (j + 1 < all.size && abs(all[j + 1].timestamp - t) <= abs(all[j].timestamp - t)) j += 1
            out += all[j]
        }
        return out
    }
}
