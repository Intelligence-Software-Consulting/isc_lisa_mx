package mx.com.iscit.lisamx.core.contribution

import mx.com.iscit.lisamx.core.framing.CameraPosition

import mx.com.iscit.lisamx.core.inference.KeypointLayout
import kotlin.math.abs

/** Lo que se midió en una toma (control de calidad y metadatos de `POST /api/app/uploads`). */
data class TakeMetrics(
    /** Del primer al último cuadro con puntos. */
    val durationMs: Int,
    /** Cuadros que pasaron por MediaPipe: son las filas del CSV. */
    val analyzedFrames: Int,
    val poseFrames: Int,
    /** Pose y al menos una mano. */
    val admissibleFrames: Int,
    /** Cuadros en los que la figura de la guía NO estaba en verde. */
    val offFrameFrames: Int = 0,
) {
    val fps: Double get() = if (durationMs <= 0 || analyzedFrames <= 1) 0.0 else (analyzedFrames - 1) / (durationMs / 1000.0)
    val validFrameRatio: Double get() = if (analyzedFrames > 0) admissibleFrames.toDouble() / analyzedFrames else 0.0
    internal val poseRatio: Double get() = if (analyzedFrames > 0) poseFrames.toDouble() / analyzedFrames else 0.0
}

/** Motivos para repetir una toma, con un mensaje concreto para quien signa. */
enum class TakeProblem(val message: String) {
    TOO_SHORT("La toma fue muy corta. Haz la seña completa, sin prisa."),
    TOO_LONG("La toma pasó de 4 segundos. Empieza la seña en cuanto termine la cuenta."),
    LOW_FRAME_RATE("El teléfono procesó muy pocos cuadros. Cierra otras apps y busca más luz."),
    BODY_NOT_VISIBLE("No se vio bien tu cuerpo. Aléjate un poco para que se vean tu cabeza, hombros y cintura."),
    HANDS_NOT_VISIBLE("No se vieron tus manos durante la seña. Súbelas un poco y mantenlas dentro del cuadro."),
    ROTATED("El teléfono giró durante la toma. Déjalo fijo y vuelve a grabar."),
    LEFT_FRAME("La figura dejó de estar en verde durante la seña. Quédate dentro de la silueta y vuelve a intentarlo.");

    /** Mensaje según quién sostiene el teléfono. Trasera (predeterminada): habla a quien graba. Frontal: a quien signa. */
    fun messageFor(camera: CameraPosition): String = if (camera != CameraPosition.BACK) message else when (this) {
        TOO_SHORT -> "La toma fue muy corta. Pide a la persona que haga la seña completa, sin prisa."
        TOO_LONG -> "La toma pasó de 4 segundos. La seña debe empezar en cuanto termine la cuenta."
        LOW_FRAME_RATE -> message
        BODY_NOT_VISIBLE -> "No se vio bien el cuerpo. Aléjate un poco para que se vean la cabeza, los hombros y la cintura de quien signa."
        HANDS_NOT_VISIBLE -> "No se vieron las manos durante la seña. Pide que las suba un poco y que no salgan del cuadro."
        ROTATED -> "El teléfono giró durante la toma. Sostenlo fijo y vuelve a grabar."
        LEFT_FRAME -> "La figura dejó de estar en verde durante la seña. Mantén a la persona dentro de la silueta y vuelve a intentarlo."
    }
}

object TakeQuality {
    /** Reglas de `contribution_contract.v1.json -> takes`, las mismas que valida el servidor. */
    fun problems(m: TakeMetrics, rules: ContributionRules = ContributionRules.V1): List<TakeProblem> {
        val out = mutableListOf<TakeProblem>()
        if (m.offFrameFrames > 0) out += TakeProblem.LEFT_FRAME
        if (m.durationMs < rules.minDurationMs) out += TakeProblem.TOO_SHORT
        if (m.durationMs > rules.maxDurationMs) out += TakeProblem.TOO_LONG
        if (m.fps < rules.minFps) out += TakeProblem.LOW_FRAME_RATE
        if (m.validFrameRatio < rules.minValidFrameRatio) {
            out += if (m.poseRatio < rules.minValidFrameRatio) TakeProblem.BODY_NOT_VISIBLE else TakeProblem.HANDS_NOT_VISIBLE
        }
        return out
    }
}

/**
 * Decide cuándo detener la toma sola: al llegar al máximo, o cuando la persona ya signó y luego baja
 * las manos por un momento. "Manos arriba" usa el mismo criterio que `SigningActivityGate`.
 */
class TakeAutoStop(
    val minSeconds: Double = 0.8,
    val maxSeconds: Double = 4.0,
    val restSeconds: Double = 0.5,
    val maxWristDepth: Float = 0.8f,
) {
    var sawSigning = false
        private set
    private var restSince: Double? = null

    /** @param elapsed segundos desde el inicio de la toma. @return `true` cuando hay que detener. */
    fun update(values: FloatArray, elapsed: Double, imageAspect: Float): Boolean {
        if (elapsed >= maxSeconds - 0.05) return true
        if (handsRaised(values, imageAspect, maxWristDepth)) {
            sawSigning = true
            restSince = null
            return false
        }
        if (!sawSigning) return false
        if (restSince == null) restSince = elapsed
        return elapsed >= minSeconds && elapsed - (restSince ?: elapsed) >= restSeconds
    }

    companion object {
        fun forRules(rules: ContributionRules) = TakeAutoStop(rules.minDurationMs / 1000.0, rules.maxDurationMs / 1000.0)

        /** Alguna muñeca en el espacio de signado. Sin hombros no se puede juzgar: cuenta como abajo. */
        fun handsRaised(v: FloatArray, imageAspect: Float, maxWristDepth: Float = 0.8f): Boolean {
            if (v.size != KeypointLayout.FEATURES_PER_FRAME) return false
            val lx = v[44]; val ly = v[45]; val rx = v[48]; val ry = v[49]
            if (!((lx != 0f || ly != 0f) && (rx != 0f || ry != 0f))) return false
            val widthInY = abs(lx - rx) / maxOf(imageAspect, 0.01f)
            if (widthInY <= 0f) return false
            val shoulderY = (ly + ry) / 2
            for (offset in intArrayOf(KeypointLayout.LEFT_HAND_OFFSET, KeypointLayout.RIGHT_HAND_OFFSET)) {
                val x = v[offset]; val y = v[offset + 1]
                if (x == 0f && y == 0f) continue
                if ((y - shoulderY) / widthInY < maxWristDepth) return true
            }
            return false
        }
    }
}
