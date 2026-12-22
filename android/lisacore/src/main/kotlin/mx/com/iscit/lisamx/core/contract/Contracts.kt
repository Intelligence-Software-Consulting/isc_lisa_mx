package mx.com.iscit.lisamx.core.contract

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import mx.com.iscit.lisamx.core.inference.KeypointLayout

/** JSON tolerante: los contratos pueden crecer sin romper versiones anteriores de la app. */
val LisaJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

class ContractException(message: String) : Exception("Contrato inválido: $message")

/** Etiquetas del modelo en el orden exacto de salida (`contracts/labels.v1.json`). No es alfabético. */
@Serializable
data class LabelSet(
    @SerialName("contract_version") val contractVersion: String,
    val count: Int,
    val labels: List<Label>,
) {
    @Serializable
    data class Label(val index: Int, val id: String) {
        /** Texto para mostrar: hoy es el mismo identificador. */
        val displayName: String get() = id
    }

    operator fun get(index: Int): Label? = labels.getOrNull(index)

    companion object {
        fun load(json: String): LabelSet {
            val set = LisaJson.decodeFromString(serializer(), json)
            if (set.labels.size != set.count || set.labels.withIndex().any { it.index != it.value.index }) {
                throw ContractException("labels.v1.json: índices fuera de orden o conteo incorrecto")
            }
            return set
        }
    }
}

/** Subconjunto tipado de `contracts/model_contract.v1.json`; el resto del JSON se ignora. */
@Serializable
data class ModelContract(
    @SerialName("contract_version") val contractVersion: String,
    val model: Model,
    val input: Input,
    val keypoints: Keypoints,
    val sequence: Sequence,
    val camera: Camera,
    val labels: LabelsInfo,
    val decision: Decision,
    val landmarker: Landmarker,
) {
    @Serializable
    data class Model(val id: String, val sha256: String)

    @Serializable
    data class Input(val shape: List<Int>, val dtype: String)

    @Serializable
    data class Keypoints(
        @SerialName("features_per_frame") val featuresPerFrame: Int,
        val blocks: List<Block>,
        @SerialName("missing_block_fill") val missingBlockFill: String,
    ) {
        @Serializable
        data class Block(
            val name: String,
            val offset: Int,
            val length: Int,
            val landmarks: Int,
            @SerialName("values_per_landmark") val valuesPerLandmark: Int,
        )
    }

    @Serializable
    data class Sequence(
        @SerialName("window_frames") val windowFrames: Int,
        @SerialName("temporal_order") val temporalOrder: String,
        @SerialName("target_fps") val targetFps: Double,
        @SerialName("fps_tolerance") val fpsTolerance: Double,
        @SerialName("inference_stride_frames") val inferenceStrideFrames: Int,
        @SerialName("reset_rules") val resetRules: ResetRules,
        /** 17-dic-2026: armar la ventana por tiempo y remuestrear a `target_fps` si el teléfono va lento. */
        @SerialName("resample_to_target_fps") val resampleToTargetFps: Boolean? = null,
    ) {
        @Serializable
        data class ResetRules(
            @SerialName("no_hands_frames") val noHandsFrames: Int,
            @SerialName("no_pose_frames") val noPoseFrames: Int,
        )
    }

    @Serializable
    data class Camera(
        @SerialName("mirror_model_input") val mirrorModelInput: Boolean,
        @SerialName("mirror_preview") val mirrorPreview: Boolean,
        @SerialName("aspect_ratio") val aspectRatio: String,
        val orientation: String,
        @SerialName("framing_reference") val framingReference: FramingReference,
    ) {
        /** Percentiles p5/p50/p95 del conjunto de entrenamiento. */
        @Serializable
        data class FramingReference(
            val nose: XY,
            @SerialName("right_shoulder_12") val rightShoulder: XY,
            @SerialName("left_shoulder_11") val leftShoulder: XY,
            @SerialName("hips_23_24_y") val hipsY: List<Double>,
            @SerialName("shoulder_width_x") val shoulderWidthX: List<Double>,
        ) {
            @Serializable
            data class XY(val x: List<Double>, val y: List<Double>)
        }
    }

    @Serializable
    data class LabelsInfo(val count: Int, val file: String)

    @Serializable
    data class Decision(
        @SerialName("accept_threshold") val acceptThreshold: Double,
        @SerialName("log_threshold") val logThreshold: Double,
        @SerialName("vote_window") val voteWindow: Int,
        @SerialName("dedupe_consecutive") val dedupeConsecutive: Boolean,
        @SerialName("max_visible_tokens") val maxVisibleTokens: Int,
        /** 22-dic-2026: regla de racha estable y cierre de episodio. */
        @SerialName("min_run_seconds") val minRunSeconds: Double? = null,
        @SerialName("min_episode_votes") val minEpisodeVotes: Int? = null,
        @SerialName("episode_margin") val episodeMargin: Double? = null,
    )

    @Serializable
    data class Landmarker(
        @SerialName("min_detection_confidence") val minDetectionConfidence: Double,
        @SerialName("min_tracking_confidence") val minTrackingConfidence: Double,
        @SerialName("mobile_options") val mobileOptionsRaw: JsonObject? = null,
    ) {
        /** Solo las opciones numéricas de `mobile_options` (umbrales de MediaPipe Tasks). */
        val mobileOptions: Map<String, Double>
            get() = mobileOptionsRaw.orEmpty().mapNotNull { (k, v) ->
                (v as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.let { k to it }
            }.toMap()
    }

    /** Valida las invariantes de las que depende el pipeline. */
    fun validate() {
        fun fail(m: String): Nothing = throw ContractException(m)
        if (keypoints.featuresPerFrame != KeypointLayout.FEATURES_PER_FRAME) {
            fail("features_per_frame = ${keypoints.featuresPerFrame}, se esperaba ${KeypointLayout.FEATURES_PER_FRAME}")
        }
        val names = keypoints.blocks.map { it.name }
        if (names != listOf("pose", "left_hand", "right_hand")) fail("orden de bloques $names, se esperaba pose|left_hand|right_hand")
        var expected = 0
        for (b in keypoints.blocks) {
            if (b.offset != expected || b.length != b.landmarks * b.valuesPerLandmark) fail("bloque ${b.name} con offset/longitud inconsistentes")
            expected += b.length
        }
        if (expected != keypoints.featuresPerFrame) fail("la suma de bloques no es 226")
        if (input.shape != listOf(1, sequence.windowFrames, keypoints.featuresPerFrame)) fail("input.shape ${input.shape} no coincide con la ventana")
        if (sequence.temporalOrder != "oldest_first") fail("temporal_order ${sequence.temporalOrder} no soportado")
        if (keypoints.missingBlockFill != "zeros") fail("missing_block_fill no soportado")
    }

    companion object {
        fun load(json: String): ModelContract = LisaJson.decodeFromString(serializer(), json)
    }
}
