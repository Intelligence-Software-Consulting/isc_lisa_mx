package mx.com.iscit.lisamx.platform.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Size
import android.view.Surface
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.suspendCancellableCoroutine
import mx.com.iscit.lisamx.core.framing.CameraPosition
import mx.com.iscit.lisamx.platform.detection.FrameAnalysis
import mx.com.iscit.lisamx.platform.detection.FrameAnalyzer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Captura con CameraX fuera del hilo principal.
 * - Trasera (predeterminada, modo intérprete); frontal para practicar: solo la VISTA PREVIA se espeja.
 * - Los cuadros que analiza el detector NUNCA van espejados (CameraX entrega la imagen del sensor tal cual).
 * - Nada se graba: cada cuadro se analiza y se descarta. No hay caso de uso de video.
 * - ImageAnalysis con KEEP_ONLY_LATEST: si el detector va lento se saltan cuadros, nunca se acumulan.
 */
class CameraController(
    private val context: Context,
    private val analyzer: FrameAnalyzer,
    val position: CameraPosition,
) {
    /** Se llama en el hilo de análisis con cada cuadro analizado. */
    @Volatile var onAnalysis: ((FrameAnalysis) -> Unit)? = null
    /** Contribución: tamaño de cada cuadro (para la proporción y para saber si el teléfono giró). */
    @Volatile var onFrameSize: ((Int, Int) -> Unit)? = null
    /** FPS efectivos de análisis (media móvil). El contrato espera 30 ± 4.5. */
    @Volatile var effectiveFps: Double = 0.0
        private set

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private var lastAnalysisNs = 0L
    @Volatile private var stopped = false

    private val resolution = ResolutionSelector.Builder()
        // 16:9 como el entrenamiento; 720p basta para los puntos.
        .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_16_9, AspectRatioStrategy.FALLBACK_RULE_AUTO))
        .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
        .build()

    suspend fun start(owner: LifecycleOwner, previewView: PreviewView, rotation: Int) {
        stopped = false
        val p = provider ?: awaitProvider().also { provider = it }
        val selector = if (position == CameraPosition.BACK) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        val prev = Preview.Builder().setResolutionSelector(resolution).setTargetRotation(rotation).build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val an = ImageAnalysis.Builder()
            .setResolutionSelector(resolution)
            .setTargetRotation(rotation)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        an.setAnalyzer(executor) { image -> process(image) }
        p.unbindAll()
        p.bindToLifecycle(owner, selector, prev, an)
        preview = prev; analysis = an
    }

    /** Al girar el teléfono: la imagen analizada sigue nivelada con el horizonte. */
    fun setRotation(rotation: Int) {
        preview?.targetRotation = rotation
        analysis?.targetRotation = rotation
    }

    fun stop() {
        stopped = true
        analysis?.clearAnalyzer()
        provider?.unbindAll()
    }

    /** Libera la cámara y el detector. */
    fun release() {
        stop()
        executor.execute { runCatching { analyzer.close() } }
        executor.shutdown()
    }

    private fun process(image: ImageProxy) {
        try {
            if (stopped) return
            val now = System.nanoTime()
            if (lastAnalysisNs > 0) {
                val fps = 1e9 / maxOf(now - lastAnalysisNs, 1_000_000L)
                effectiveFps = if (effectiveFps == 0.0) fps else effectiveFps * 0.9 + fps * 0.1
            }
            lastAnalysisNs = now
            val bitmap = upright(image.toBitmap(), image.imageInfo.rotationDegrees)
            onFrameSize?.invoke(bitmap.width, bitmap.height)
            val ts = image.imageInfo.timestamp / 1e9
            analyzer.analyze(bitmap, ts)?.let { a -> onAnalysis?.invoke(a) }
        } catch (_: Throwable) {
            // Un cuadro dañado no debe tumbar la cámara.
        } finally {
            image.close()
        }
    }

    private fun upright(b: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return b
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    private suspend fun awaitProvider(): ProcessCameraProvider = suspendCancellableCoroutine { cont ->
        val f = ProcessCameraProvider.getInstance(context)
        f.addListener({
            try { cont.resume(f.get()) } catch (e: Exception) { cont.resumeWithException(e) }
        }, ContextCompat.getMainExecutor(context))
    }

    companion object {
        fun displayRotation(context: Context): Int =
            (context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
    }
}
