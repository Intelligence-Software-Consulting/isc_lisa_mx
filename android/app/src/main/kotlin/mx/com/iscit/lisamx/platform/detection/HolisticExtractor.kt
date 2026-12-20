package mx.com.iscit.lisamx.platform.detection

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.holisticlandmarker.HolisticLandmarker
import mx.com.iscit.lisamx.core.inference.HolisticConversion
import mx.com.iscit.lisamx.core.inference.Landmark3D
import mx.com.iscit.lisamx.core.inference.PoseLandmark
import kotlin.math.roundToLong

/**
 * Extrae los 226 valores por cuadro con MediaPipe Tasks HolisticLandmarker.
 * - La imagen llega rotada al horizonte y SIN espejo, así que las manos conservan la etiqueta de MediaPipe.
 * - Modo VIDEO con marcas de tiempo en milisegundos estrictamente crecientes.
 * - Umbrales de `model_contract.landmarker.mobile_options` (los mismos que iOS).
 */
class HolisticExtractor(context: Context, options: Map<String, Double>) : FrameAnalyzer {
    companion object {
        const val MODEL_ASSET = "model/holistic_landmarker.task"
        fun isAvailable(context: Context): Boolean =
            runCatching { context.assets.list("model")?.contains("holistic_landmarker.task") == true }.getOrDefault(false)

        /** Confianza del punto para la guía: visibility; si no viene, presence; si tampoco, 1 dentro de la imagen. */
        fun confidence(l: NormalizedLandmark): Float {
            l.visibility().orElse(null)?.let { return it }
            l.presence().orElse(null)?.let { return it }
            return if (l.x() in 0f..1f && l.y() in 0f..1f) 1f else 0f
        }
    }

    private val landmarker: HolisticLandmarker
    private var lastTimestampMs = -1L

    init {
        fun opt(key: String, default: Double) = (options[key] ?: default).toFloat()
        val o = HolisticLandmarker.HolisticLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL_ASSET).build())
            .setRunningMode(RunningMode.VIDEO)
            .setMinPoseDetectionConfidence(opt("minPoseDetectionConfidence", 0.85))
            .setMinFaceDetectionConfidence(opt("minFaceDetectionConfidence", 0.85))
            .setMinPosePresenceConfidence(opt("minPosePresenceConfidence", 0.25))
            .setMinFacePresenceConfidence(opt("minFacePresenceConfidence", 0.25))
            .setMinHandLandmarksConfidence(opt("minHandLandmarksConfidence", 0.25))
            .setOutputFaceBlendshapes(false)
            .setOutputPoseSegmentationMasks(false)
            .build()
        landmarker = HolisticLandmarker.createFromOptions(context, o)
    }

    override fun analyze(bitmap: Bitmap, timestamp: Double): FrameAnalysis? {
        var ms = (timestamp * 1000).roundToLong()
        if (ms <= lastTimestampMs) ms = lastTimestampMs + 1 // MediaPipe exige tiempos crecientes
        lastTimestampMs = ms
        val luma = meanLuma(bitmap)
        val result = runCatching { landmarker.detectForVideo(BitmapImageBuilder(bitmap).build(), ms) }.getOrNull() ?: return null

        val poseLms = result.poseLandmarks()
        val pose = if (poseLms.isEmpty()) null else poseLms.map { PoseLandmark(it.x(), it.y(), it.z(), confidence(it)) }
        fun hand(lms: List<NormalizedLandmark>) = if (lms.isEmpty()) null else lms.map { Landmark3D(it.x(), it.y(), it.z()) }
        val converted = runCatching {
            HolisticConversion.convert(pose, hand(result.leftHandLandmarks()), hand(result.rightHandLandmarks()),
                timestamp, bitmap.width > bitmap.height, luma)
        }.getOrNull() ?: return null
        return FrameAnalysis(converted.observation, converted.frame, bitmap.width, bitmap.height)
    }

    override fun close() = landmarker.close()
}
