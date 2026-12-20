package mx.com.iscit.lisamx.core.framing

import mx.com.iscit.lisamx.core.contract.ModelContract

/** Punto 2D normalizado en la imagen SIN espejo, origen arriba a la izquierda. */
data class Joint(val x: Double, val y: Double, val confidence: Double)

/**
 * Lo mínimo que la guía de encuadre necesita de un cuadro. `left`/`right` son anatómicos del señante.
 * @param timestamp segundos.
 * @param meanLuma luminancia media en [0,1]; `null` si no se midió.
 */
data class BodyObservation(
    val timestamp: Double,
    val nose: Joint? = null,
    val leftShoulder: Joint? = null,
    val rightShoulder: Joint? = null,
    val handsVisible: Int = 0,
    val meanLuma: Double? = null,
    val isLandscape: Boolean = true,
)

/**
 * Puntos de referencia de la silueta guía, normalizados en la imagen SIN espejo.
 * Horizontal: medianas p50 del entrenamiento. Vertical: `framing_guidance.portrait.geometry`.
 */
data class SilhouetteGeometry(
    val noseX: Double, val noseY: Double,
    val rightShoulderX: Double, val leftShoulderX: Double,
    val shoulderY: Double,
    val hipsY: Double,
) {
    val shoulderWidth: Double get() = leftShoulderX - rightShoulderX

    /** Observación sintética que coincide con la silueta (pruebas y vistas previas). */
    fun idealObservation(t: Double, landscape: Boolean, hands: Int = 1) = BodyObservation(
        timestamp = t,
        nose = Joint(noseX, noseY, 0.95),
        leftShoulder = Joint(leftShoulderX, shoulderY, 0.95),
        rightShoulder = Joint(rightShoulderX, shoulderY, 0.95),
        handsVisible = hands, meanLuma = 0.5, isLandscape = landscape,
    )

    companion object {
        fun landscape(ref: ModelContract.Camera.FramingReference) = SilhouetteGeometry(
            noseX = ref.nose.x[1], noseY = ref.nose.y[1],
            rightShoulderX = ref.rightShoulder.x[1], leftShoulderX = ref.leftShoulder.x[1],
            shoulderY = (ref.rightShoulder.y[1] + ref.leftShoulder.y[1]) / 2,
            hipsY = minOf(ref.hipsY[1], 0.98),
        )

        fun portrait(g: FramingGuidance.Portrait.Geometry) = SilhouetteGeometry(
            noseX = g.noseX, noseY = g.noseY,
            rightShoulderX = g.rightShoulderX, leftShoulderX = g.leftShoulderX,
            shoulderY = g.shoulderY, hipsY = minOf(g.hipsY, 0.98),
        )
    }
}
