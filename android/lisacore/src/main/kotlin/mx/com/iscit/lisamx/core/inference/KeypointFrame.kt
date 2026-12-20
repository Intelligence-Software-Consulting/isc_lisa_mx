package mx.com.iscit.lisamx.core.inference

/** Distribución de los 226 valores por cuadro: [POSE 100 | LH 63 | RH 63]. */
object KeypointLayout {
    const val POSE_LANDMARKS = 25
    const val POSE_VALUES = 4          // x, y, z, visibility
    const val HAND_LANDMARKS = 21
    const val HAND_VALUES = 3          // x, y, z
    const val POSE_LENGTH = POSE_LANDMARKS * POSE_VALUES   // 100
    const val HAND_LENGTH = HAND_LANDMARKS * HAND_VALUES   // 63
    const val POSE_OFFSET = 0
    const val LEFT_HAND_OFFSET = POSE_LENGTH               // 100
    const val RIGHT_HAND_OFFSET = POSE_LENGTH + HAND_LENGTH // 163
    const val FEATURES_PER_FRAME = POSE_LENGTH + 2 * HAND_LENGTH // 226
}

data class Landmark3D(val x: Float, val y: Float, val z: Float)

data class PoseLandmark(val x: Float, val y: Float, val z: Float, val visibility: Float)

class KeypointException(message: String) : Exception(message)

/**
 * Un cuadro de puntos ya en el espacio del modelo: imagen sin espejo, coordenadas crudas de MediaPipe,
 * manos con la etiqueta (left/right) que asigna MediaPipe. Bloques ausentes = ceros.
 * @param timestamp segundos.
 */
class KeypointFrame(
    pose: List<PoseLandmark>?,
    leftHand: List<Landmark3D>?,
    rightHand: List<Landmark3D>?,
    val timestamp: Double,
) {
    val values: FloatArray = FloatArray(KeypointLayout.FEATURES_PER_FRAME)
    val hasPose: Boolean = pose != null
    val hasLeftHand: Boolean = leftHand != null
    val hasRightHand: Boolean = rightHand != null

    init {
        if (pose != null) {
            if (pose.size < KeypointLayout.POSE_LANDMARKS) throw KeypointException("pose con ${pose.size} puntos")
            for (i in 0 until KeypointLayout.POSE_LANDMARKS) {
                val p = pose[i]; val o = KeypointLayout.POSE_OFFSET + i * 4
                values[o] = p.x; values[o + 1] = p.y; values[o + 2] = p.z; values[o + 3] = p.visibility
            }
        }
        for ((hand, offset, name) in listOf(
            Triple(leftHand, KeypointLayout.LEFT_HAND_OFFSET, "left_hand"),
            Triple(rightHand, KeypointLayout.RIGHT_HAND_OFFSET, "right_hand"),
        )) {
            if (hand == null) continue
            if (hand.size != KeypointLayout.HAND_LANDMARKS) throw KeypointException("$name con ${hand.size} puntos")
            for (i in 0 until KeypointLayout.HAND_LANDMARKS) {
                val p = hand[i]; val o = offset + i * 3
                values[o] = p.x; values[o + 1] = p.y; values[o + 2] = p.z
            }
        }
    }

    /** Regla de admisión del contrato: pose y al menos una mano. */
    val isAdmissible: Boolean get() = hasPose && (hasLeftHand || hasRightHand)
}
