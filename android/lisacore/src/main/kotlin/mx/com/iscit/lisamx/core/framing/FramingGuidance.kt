package mx.com.iscit.lisamx.core.framing

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mx.com.iscit.lisamx.core.contract.ContractException
import mx.com.iscit.lisamx.core.contract.LisaJson

/** Cámara en uso. Trasera = modo intérprete (predeterminado); frontal = práctica personal. */
enum class CameraPosition(val raw: String) {
    BACK("back"), FRONT("front");

    companion object {
        fun from(raw: String?): CameraPosition = entries.firstOrNull { it.raw == raw } ?: BACK
    }
}

/** Problemas de encuadre. `id` es el del contrato. */
enum class FramingIssue(val id: String) {
    ROTATE_DEVICE("rotate_device"),
    LOW_LIGHT("low_light"),
    NO_PERSON("no_person"),
    TOO_CLOSE("too_close"),
    TOO_FAR("too_far"),
    MOVE_LEFT("move_left"),
    MOVE_RIGHT("move_right"),
    RAISE_PHONE("raise_phone"),
    LOWER_PHONE("lower_phone"),
    CENTER_FACE("center_face"),
    SHOW_HANDS("show_hands"),
    HOLD_STEADY("hold_steady"),
}

/** `contracts/framing_guidance.v1.json`: umbrales, tiempos y mensajes de la guía de encuadre. */
@Serializable
data class FramingGuidance(
    @SerialName("contract_version") val contractVersion: String,
    val orientation: Orientation,
    val timing: Timing,
    val thresholds: Thresholds,
    val issues: List<IssueSpec>,
    val states: States,
    val portrait: Portrait,
) {
    @Serializable
    data class Orientation(
        val preferred: String,
        @SerialName("allow_portrait") val allowPortrait: Boolean,
        @SerialName("portrait_warning_es") val portraitWarningEs: String,
    )

    @Serializable
    data class Portrait(val geometry: Geometry, val thresholds: PositionThresholds) {
        @Serializable
        data class Geometry(
            @SerialName("nose_x") val noseX: Double,
            @SerialName("nose_y") val noseY: Double,
            @SerialName("right_shoulder_x") val rightShoulderX: Double,
            @SerialName("left_shoulder_x") val leftShoulderX: Double,
            @SerialName("shoulder_y") val shoulderY: Double,
            @SerialName("hips_y") val hipsY: Double,
        )
    }

    @Serializable
    data class PositionThresholds(
        @SerialName("shoulder_width_x") val shoulderWidthX: Range,
        @SerialName("shoulder_center_x") val shoulderCenterX: Range,
        @SerialName("nose_y") val noseY: Range,
    )

    @Serializable
    data class Timing(
        @SerialName("stable_seconds_to_ready") val stableSecondsToReady: Double,
        @SerialName("leave_ready_after_seconds") val leaveReadyAfterSeconds: Double,
        @SerialName("message_min_hold_seconds") val messageMinHoldSeconds: Double,
        @SerialName("announcement_min_interval_seconds") val announcementMinIntervalSeconds: Double,
    )

    @Serializable
    data class Range(val min: Double, val max: Double)

    @Serializable
    data class Thresholds(
        @SerialName("shoulder_width_x") val shoulderWidthX: Range,
        @SerialName("shoulder_center_x") val shoulderCenterX: Range,
        @SerialName("nose_y") val noseY: Range,
        @SerialName("min_joint_confidence") val minJointConfidence: Double,
        @SerialName("min_hands_visible") val minHandsVisible: Int,
        @SerialName("min_mean_luma") val minMeanLuma: Double,
        @SerialName("max_torso_speed_per_second") val maxTorsoSpeedPerSecond: Double,
    )

    @Serializable
    data class IssueSpec(
        val id: String,
        val priority: Int,
        /** Para la persona que signa (cámara frontal). */
        @SerialName("message_es") val messageEs: String,
        /** Para quien sostiene el teléfono (cámara trasera, modo intérprete). */
        @SerialName("message_back_es") val messageBackEs: String,
    )

    @Serializable
    data class StateSpec(@SerialName("message_es") val messageEs: String? = null, val silhouette: String)

    @Serializable
    data class States(val searching: StateSpec, val stabilizing: StateSpec, val ready: StateSpec)

    /** Rangos de posición para la orientación de la imagen. */
    fun positionThresholds(landscape: Boolean): PositionThresholds =
        if (landscape) PositionThresholds(thresholds.shoulderWidthX, thresholds.shoulderCenterX, thresholds.noseY)
        else portrait.thresholds

    fun message(issue: FramingIssue, camera: CameraPosition = CameraPosition.BACK): String {
        val spec = issues.firstOrNull { it.id == issue.id } ?: return issue.id
        return if (camera == CameraPosition.BACK) spec.messageBackEs else spec.messageEs
    }

    fun priority(issue: FramingIssue): Int = issues.firstOrNull { it.id == issue.id }?.priority ?: Int.MAX_VALUE

    companion object {
        fun load(json: String): FramingGuidance {
            val g = LisaJson.decodeFromString(serializer(), json)
            val known = FramingIssue.entries.map { it.id }.toSet()
            val declared = g.issues.map { it.id }.toSet()
            if (known != declared) {
                throw ContractException("framing_guidance: issues ${(known - declared) + (declared - known)} no coinciden con el código")
            }
            return g
        }
    }
}
