package mx.com.iscit.lisamx.core.inference

import mx.com.iscit.lisamx.core.framing.BodyObservation
import mx.com.iscit.lisamx.core.framing.Joint

/**
 * Convierte la salida de MediaPipe Holistic en el `KeypointFrame` de 226 valores y en la
 * `BodyObservation` de la guía de encuadre. Pura, para probarla sin cámara.
 */
object HolisticConversion {
    const val NOSE = 0
    const val LEFT_SHOULDER = 11
    const val RIGHT_SHOULDER = 12

    data class Result(val frame: KeypointFrame, val observation: BodyObservation)

    /**
     * @param pose 33 puntos (x, y, z, visibility) en la imagen SIN espejo, o `null`.
     * @param leftHand / rightHand 21 puntos con la etiqueta que da MediaPipe, o `null`.
     */
    fun convert(
        pose: List<PoseLandmark>?, leftHand: List<Landmark3D>?, rightHand: List<Landmark3D>?,
        timestamp: Double, isLandscape: Boolean, meanLuma: Double?,
    ): Result {
        val p = pose?.takeIf { it.size >= KeypointLayout.POSE_LANDMARKS }
        val l = leftHand?.takeIf { it.size == KeypointLayout.HAND_LANDMARKS }
        val r = rightHand?.takeIf { it.size == KeypointLayout.HAND_LANDMARKS }
        val frame = KeypointFrame(p, l, r, timestamp)
        fun joint(i: Int): Joint? = p?.get(i)?.let { Joint(it.x.toDouble(), it.y.toDouble(), it.visibility.toDouble()) }
        val obs = BodyObservation(
            timestamp = timestamp,
            nose = joint(NOSE), leftShoulder = joint(LEFT_SHOULDER), rightShoulder = joint(RIGHT_SHOULDER),
            handsVisible = (if (l == null) 0 else 1) + (if (r == null) 0 else 1),
            meanLuma = meanLuma, isLandscape = isLandscape,
        )
        return Result(frame, obs)
    }
}
