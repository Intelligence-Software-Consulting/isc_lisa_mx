package mx.com.iscit.lisamx.platform.detection

import android.graphics.Bitmap
import mx.com.iscit.lisamx.core.framing.BodyObservation
import mx.com.iscit.lisamx.core.inference.KeypointFrame

/** Resultado de analizar un cuadro de cámara. */
class FrameAnalysis(
    /** Para la guía de encuadre. */
    val observation: BodyObservation,
    /** Los 226 valores del modelo; `null` si no hay detector de puntos. */
    val keypoints: KeypointFrame?,
    val imageWidth: Int,
    val imageHeight: Int,
)

/** Cualquier detector que la cámara pueda usar. Se llama en el hilo de análisis, nunca en el principal. */
interface FrameAnalyzer : AutoCloseable {
    /**
     * @param bitmap imagen YA rotada al horizonte y SIN espejo (contrato: mirror_model_input = false).
     * @param timestamp segundos, crecientes.
     */
    fun analyze(bitmap: Bitmap, timestamp: Double): FrameAnalysis?
    override fun close() {}
}

/** Luminancia media en [0,1], muestreando 1 de cada 16 píxeles por eje (Rec. 601). */
fun meanLuma(bitmap: Bitmap): Double? {
    val w = bitmap.width; val h = bitmap.height
    if (w == 0 || h == 0) return null
    var sum = 0L; var n = 0
    var y = 0
    while (y < h) {
        var x = 0
        while (x < w) {
            val c = bitmap.getPixel(x, y)
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            sum += (77 * r + 150 * g + 29 * b) shr 8
            n++
            x += 16
        }
        y += 16
    }
    return if (n > 0) sum.toDouble() / n / 255.0 else null
}

/** Sin detector (falta holistic_landmarker.task): la guía siempre pide apuntar a la persona. */
class NoDetectorAnalyzer : FrameAnalyzer {
    override fun analyze(bitmap: Bitmap, timestamp: Double) = FrameAnalysis(
        BodyObservation(timestamp, meanLuma = meanLuma(bitmap), isLandscape = bitmap.width > bitmap.height),
        null, bitmap.width, bitmap.height,
    )
}
