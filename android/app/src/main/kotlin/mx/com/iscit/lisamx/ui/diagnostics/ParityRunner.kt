package mx.com.iscit.lisamx.ui.diagnostics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.serialization.Serializable
import mx.com.iscit.lisamx.core.contract.LisaJson
import mx.com.iscit.lisamx.core.contract.ModelContract
import mx.com.iscit.lisamx.core.inference.InferenceEngine
import mx.com.iscit.lisamx.core.inference.KeypointLayout
import mx.com.iscit.lisamx.core.recognition.RecognitionPipeline
import mx.com.iscit.lisamx.platform.detection.HolisticExtractor
import java.io.File

/**
 * «Prueba con un video»: pasa un video cuadro por cuadro por el MISMO camino que la cámara
 * (MediaPipe Holistic → ventana → modelo → votación) y resume qué detectó y qué reconoció.
 * Exporta los 226 valores por cuadro en JSON para `ml/scripts/compare_parity.py`.
 * No guarda video: solo números, y solo cuando la persona los comparte. Réplica de `ParityView.swift`.
 */
object ParityRunner {
    @Serializable
    class Export(
        val format: String = "lisa-parity-android-v1",
        val video: String,
        val width: Int,
        val height: Int,
        val nominalFPS: Float,
        val landmarker: String = "MediaPipe Tasks HolisticLandmarker (Android, modo video)",
        val options: Map<String, Double>,
        /** 226 valores por cuadro decodificado, en orden; ceros donde no hubo detección. */
        val frames: List<FloatArray>,
        val timestamps: List<Double>,
        val elapsedSeconds: Double,
    )

    data class Candidate(val index: Int, val share: Double)

    data class Summary(
        val frames: Int,
        val processingFPS: Double,
        val poseFraction: Double,
        val handFraction: Double,
        val inferences: Int,
        val idleWindows: Int,
        val words: List<Int>,
        val topCandidates: List<Candidate>,
    )

    class Result(val json: File, val summary: Summary)

    /** Llamar fuera del hilo principal. */
    suspend fun process(
        context: Context, uri: Uri, title: String, options: Map<String, Double>,
        contract: ModelContract, engine: InferenceEngine, progress: (Double) -> Unit,
    ): Result {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, uri)
            fun meta(key: Int) = mmr.extractMetadata(key)
            val durationMs = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val rotation = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            var width = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var height = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (rotation % 180 != 0) { val t = width; width = height; height = t }
            val frameCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() else null
            val fps = when {
                frameCount != null && durationMs > 0 -> frameCount * 1000f / durationMs
                else -> meta(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 30f
            }.takeIf { it in 1f..240f } ?: 30f
            val total = frameCount ?: (durationMs * fps / 1000f).toInt()
            if (total <= 0) throw IllegalArgumentException("El video no tiene cuadros legibles.")

            // Instancia propia en modo video: tiempos del archivo, no del reloj.
            val extractor = HolisticExtractor(context, options)
            try {
                engine.warmUp()
                val pipeline = RecognitionPipeline(contract)
                val frames = ArrayList<FloatArray>(total)
                val times = ArrayList<Double>(total)
                val topCounts = HashMap<Int, Int>()
                val words = mutableListOf<Int>()
                var poseFrames = 0; var handFrames = 0; var inferences = 0; var idle = 0
                val start = System.nanoTime()
                for (i in 0 until total) {
                    val t = i / fps.toDouble()
                    val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && frameCount != null)
                        runCatching { mmr.getFrameAtIndex(i) }.getOrNull()
                    else mmr.getFrameAtTime((t * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)
                    val bitmap = raw?.let { upright(it, rotation, width, height) }
                    val analysis = bitmap?.let { extractor.analyze(it, t) }
                    val kp = analysis?.keypoints
                    frames += kp?.values ?: FloatArray(KeypointLayout.FEATURES_PER_FRAME)
                    times += t
                    if (analysis != null && kp != null) {
                        if (kp.hasPose) poseFrames++
                        if (kp.hasLeftHand || kp.hasRightHand) handFrames++
                        pipeline.imageAspect = if (analysis.observation.isLandscape) 9f / 16f else 16f / 9f
                        val wasIdle = pipeline.isIdle
                        val action = pipeline.ingest(kp)
                        when (action) {
                            is RecognitionPipeline.FrameAction.Infer -> {
                                val out = engine.predict(action.input)
                                inferences++
                                out.top?.let { topCounts[it.index] = (topCounts[it.index] ?: 0) + 1 }
                                (pipeline.handle(out) as? RecognitionPipeline.Decision.Accepted)?.let { words += it.index }
                            }
                            is RecognitionPipeline.FrameAction.EpisodeEnded -> {
                                (action.decision as? RecognitionPipeline.Decision.Accepted)?.let { words += it.index }
                                if (pipeline.isIdle && !wasIdle) idle++
                            }
                            is RecognitionPipeline.FrameAction.Reset ->
                                (action.decision as? RecognitionPipeline.Decision.Accepted)?.let { words += it.index }
                            RecognitionPipeline.FrameAction.None -> Unit
                        }
                    }
                    if (i % 15 == 0) progress(i.toDouble() / total)
                }
                val elapsed = (System.nanoTime() - start) / 1e9
                val n = frames.size
                val denom = maxOf(1, inferences).toDouble()
                val summary = Summary(
                    frames = n,
                    processingFPS = if (elapsed > 0) n / elapsed else 0.0,
                    poseFraction = if (n > 0) poseFrames.toDouble() / n else 0.0,
                    handFraction = if (n > 0) handFrames.toDouble() / n else 0.0,
                    inferences = inferences, idleWindows = idle, words = words,
                    topCandidates = topCounts.entries.sortedByDescending { it.value }.take(5).map { Candidate(it.key, it.value / denom) },
                )
                val base = title.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "video" }
                val dir = File(context.cacheDir, "parity").apply { mkdirs() }
                val dest = File(dir, "${base}_android_keypoints.json")
                dest.writeText(LisaJson.encodeToString(Export.serializer(),
                    Export(video = title, width = width, height = height, nominalFPS = fps, options = options,
                        frames = frames, timestamps = times, elapsedSeconds = elapsed)))
                progress(1.0)
                return Result(dest, summary)
            } finally {
                extractor.close()
            }
        } finally {
            mmr.release()
        }
    }

    /** Algunos teléfonos entregan los cuadros sin aplicar la rotación guardada en el video: se corrige aquí. */
    private fun upright(b: Bitmap, rotation: Int, width: Int, height: Int): Bitmap {
        val alreadyUpright = rotation % 180 == 0 || (b.width > b.height) == (width > height)
        val src = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
        if (alreadyUpright) return src
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
    }
}
