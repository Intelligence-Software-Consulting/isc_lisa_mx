package mx.com.iscit.lisamx.core.framing

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Evalúa un cuadro aislado y devuelve todos los problemas, del más prioritario al menos.
 * La estabilidad del torso necesita historia, así que se mide aquí con un suavizado simple.
 * Réplica de `ios/LisaCore/.../Framing/FramingEvaluator.swift`.
 */
class FramingEvaluator(val guidance: FramingGuidance) {
    private var lastTorso: Triple<Double, Double, Double>? = null
    private var smoothedSpeed = 0.0

    fun reset() { lastTorso = null; smoothedSpeed = 0.0 }

    fun evaluate(o: BodyObservation): List<FramingIssue> {
        val th = guidance.thresholds
        val pos = guidance.positionThresholds(o.isLandscape)
        val issues = mutableSetOf<FramingIssue>()

        if (!o.isLandscape && !guidance.orientation.allowPortrait) issues += FramingIssue.ROTATE_DEVICE
        o.meanLuma?.let { if (it < th.minMeanLuma) issues += FramingIssue.LOW_LIGHT }

        fun ok(j: Joint?): Joint? = j?.takeIf { it.confidence >= th.minJointConfidence }
        val nose = ok(o.nose); val ls = ok(o.leftShoulder); val rs = ok(o.rightShoulder)

        if (nose == null && ls == null && rs == null) {
            issues += FramingIssue.NO_PERSON
            lastTorso = null
            return sorted(issues)
        }

        if (ls != null && rs != null) {
            val width = abs(ls.x - rs.x)
            if (width > pos.shoulderWidthX.max) issues += FramingIssue.TOO_CLOSE
            if (width < pos.shoulderWidthX.min) issues += FramingIssue.TOO_FAR
            // En la imagen sin espejo, el lado derecho del señante queda a la izquierda.
            val cx = (ls.x + rs.x) / 2
            if (cx < pos.shoulderCenterX.min) issues += FramingIssue.MOVE_LEFT
            if (cx > pos.shoulderCenterX.max) issues += FramingIssue.MOVE_RIGHT
            val cy = (ls.y + rs.y) / 2
            updateSpeed(cx, cy, o.timestamp)
            if (smoothedSpeed > th.maxTorsoSpeedPerSecond) issues += FramingIssue.HOLD_STEADY
        } else {
            issues += FramingIssue.CENTER_FACE
            lastTorso = null
        }

        if (nose != null) {
            // Cabeza muy arriba: el teléfono está bajo. Cabeza muy abajo: el teléfono está alto.
            if (nose.y < pos.noseY.min) issues += FramingIssue.RAISE_PHONE
            if (nose.y > pos.noseY.max) issues += FramingIssue.LOWER_PHONE
        } else {
            issues += FramingIssue.CENTER_FACE
        }

        if (o.handsVisible < th.minHandsVisible) issues += FramingIssue.SHOW_HANDS
        return sorted(issues)
    }

    private fun updateSpeed(x: Double, y: Double, t: Double) {
        val last = lastTorso
        lastTorso = Triple(x, y, t)
        if (last == null) return
        val dt = t - last.third
        if (dt <= 0.001 || dt >= 1) return
        val v = hypot(x - last.first, y - last.second) / dt
        // Media móvil exponencial con constante de tiempo ~0.3 s.
        val alpha = minOf(1.0, dt / 0.3)
        smoothedSpeed += alpha * (v - smoothedSpeed)
    }

    private fun sorted(xs: Collection<FramingIssue>) = xs.sortedBy { guidance.priority(it) }
}
