package mx.com.iscit.lisamx.ui.contribute

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WavingHand
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mx.com.iscit.lisamx.core.contribution.KeypointRecording
import mx.com.iscit.lisamx.core.framing.CameraPosition
import mx.com.iscit.lisamx.core.framing.SilhouetteGeometry
import mx.com.iscit.lisamx.core.inference.KeypointLayout
import mx.com.iscit.lisamx.platform.camera.CameraController
import mx.com.iscit.lisamx.platform.detection.HolisticExtractor
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.ui.components.ImmersiveCameraWindow
import mx.com.iscit.lisamx.ui.components.LockOrientation
import mx.com.iscit.lisamx.ui.components.OverlayCard
import mx.com.iscit.lisamx.ui.components.PrimaryButton
import mx.com.iscit.lisamx.ui.components.RecordButton
import mx.com.iscit.lisamx.ui.components.RoundIconButton
import mx.com.iscit.lisamx.ui.components.SecondaryButton
import mx.com.iscit.lisamx.ui.components.TakeDots
import mx.com.iscit.lisamx.ui.components.lisaHaptic
import mx.com.iscit.lisamx.ui.recognize.SilhouetteOverlay
import mx.com.iscit.lisamx.ui.recognize.SilhouetteStyle
import mx.com.iscit.lisamx.ui.theme.Brand

/** Pantalla completa para grabar las tomas de una palabra. Réplica de `RecordTakeView.swift`. */
@Composable
fun RecordTakeScreen(target: ContributionTarget, onClose: () -> Unit) {
    val container = rememberContainer()
    val contracts = container.contracts
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    LockOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR)
    ImmersiveCameraWindow()

    val m = remember { RecordTakeController(target, container.contributions, contracts) }
    DisposableEffect(m) {
        m.onHaptic = { ok ->
            if (container.settings.haptics) view.lisaHaptic(ok)
        }
        onDispose { m.dispose() }
    }

    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (!granted) m.fail("LISA Mx necesita la cámara para grabar tus señas. Actívala en Ajustes > Apps > LISA Mx > Permisos.")
    }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    // Cámara + detector: se recrean al cambiar de cámara. Cada cuadro se analiza y se descarta.
    var camera by remember { mutableStateOf<CameraController?>(null) }
    DisposableEffect(m.position, hasPermission) {
        var cam: CameraController? = null
        var disposed = false
        val job = scope.launch {
            if (!hasPermission) { launcher.launch(Manifest.permission.CAMERA); return@launch }
            if (!HolisticExtractor.isAvailable(context)) {
                m.fail("Falta el modelo de MediaPipe en esta versión de la app. Sin él no se pueden revisar las tomas.")
                return@launch
            }
            val extractor = try {
                withContext(Dispatchers.IO) { HolisticExtractor(context, contracts.model.landmarker.mobileOptions) }
            } catch (e: Exception) {
                m.fail("No se pudo iniciar el detector de manos y cuerpo."); return@launch
            }
            if (disposed) { extractor.close(); return@launch }
            val c = CameraController(context, extractor, m.position)
            c.onFrameSize = { w, h -> m.monitor.append(w, h) }
            c.onAnalysis = { a -> m.post(a) }
            cam = c; camera = c
            try { c.start(lifecycleOwner, previewView, CameraController.displayRotation(context)) }
            catch (e: Exception) { m.fail("No se pudo abrir la cámara.") }
        }
        onDispose {
            disposed = true
            job.cancel()
            cam?.onAnalysis = null; cam?.onFrameSize = null
            cam?.release()
            camera = null
        }
    }
    val configuration = LocalConfiguration.current
    LaunchedEffect(configuration.orientation, camera) { camera?.setRotation(CameraController.displayRotation(context)) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize().semantics {
            contentDescription = if (m.position == CameraPosition.FRONT) "Vista de la cámara frontal" else "Vista de la cámara trasera"
        })
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val landscape = maxWidth > maxHeight
            val showsSilhouette = m.phase == RecordPhase.Framing || m.phase is RecordPhase.Countdown || m.phase is RecordPhase.Recording
            if (showsSilhouette) {
                SilhouetteOverlay(
                    style = SilhouetteStyle.of(m.framing), mirrored = m.position == CameraPosition.FRONT, landscape = landscape,
                    geometry = if (landscape) SilhouetteGeometry.landscape(contracts.model.camera.framingReference)
                    else SilhouetteGeometry.portrait(contracts.framing.portrait.geometry),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                TopBar(m, onClose, onSwitch = { m.switchCamera() })
                Spacer(Modifier.weight(1f))
                when (val p = m.phase) {
                    RecordPhase.Intro -> IntroCard(m)
                    RecordPhase.Framing -> FramingPanel(m)
                    is RecordPhase.Countdown -> { CountdownBadge(p.n) { m.cancelCountdown() }; Spacer(Modifier.weight(1f)) }
                    is RecordPhase.Recording -> RecordingPanel(p.progress) { m.stopTakeManually() }
                    RecordPhase.Checking -> BusyCard("Revisando la toma…")
                    RecordPhase.Sending -> BusyCard("Enviando…")
                    RecordPhase.Review -> m.draft?.let { ReviewPanel(it, m) }
                    is RecordPhase.Problem -> ProblemCard(p.message) { m.beginFraming() }
                    RecordPhase.Complete -> CompleteCard(m, onClose)
                    is RecordPhase.Error -> ProblemCard(p.message, "Cerrar", onClose)
                }
            }
        }
    }
}

@Composable
private fun TopBar(m: RecordTakeController, onClose: () -> Unit, onSwitch: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        RoundIconButton(Icons.Filled.Close, "Cerrar", onClose)
        Spacer(Modifier.weight(1f))
        Column(
            Modifier.clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 14.dp, vertical = 8.dp)
                .semantics(mergeDescendants = true) {},
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(m.target.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Brand.white)
            TakeDots(m.takesTotal, m.minTakes)
        }
        Spacer(Modifier.weight(1f))
        RoundIconButton(Icons.Filled.Cameraswitch,
            if (m.position == CameraPosition.FRONT) "Usar la cámara trasera (alguien más te graba)" else "Usar la cámara frontal",
            onSwitch, enabled = m.phase == RecordPhase.Framing || m.phase == RecordPhase.Intro)
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) =
    OverlayCard(Modifier.border(1.dp, Brand.stroke, RoundedCornerShape(22.dp))) { content() }

@Composable
private fun CardLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null, tint = Brand.white, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Brand.white)
    }
}

@Composable
private fun IntroCard(m: RecordTakeController) = Card {
    Text("Vas a grabar «${m.target.title}»", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center, color = Brand.white)
    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CardLine(Icons.Filled.WavingHand, "Haz la seña como la haces todos los días.")
        CardLine(Icons.Filled.Repeat, "Graba ${m.minTakes} tomas. Entre una y otra baja las manos.")
        CardLine(Icons.Filled.ScreenRotation, "Coloca el teléfono fijo, de preferencia horizontal.")
        CardLine(Icons.Filled.Visibility, "Antes de enviar podrás ver cada toma.")
    }
    PrimaryButton("Ya la conozco, empezar", { m.beginFraming() })
}

@Composable
private fun FramingPanel(m: RecordTakeController) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        m.notice?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Brand.white,
                modifier = Modifier.clip(CircleShape).background(Brand.goStrong).padding(horizontal = 14.dp, vertical = 8.dp))
        }
        Text(
            if (m.framing.isReady) "Listo. Pulsa grabar y haz la seña al terminar la cuenta." else m.framingMessage,
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, color = Brand.white,
            modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.65f))
                .padding(horizontal = 16.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        RecordButton("Grabar toma ${m.takesTotal + 1}", m.framing.isReady, { m.startTake() },
            Modifier.widthIn(max = 420.dp), icon = Icons.Filled.FiberManualRecord)
    }
}

@Composable
private fun CountdownBadge(n: Int, cancel: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(160.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f))
            .semantics { contentDescription = "Grabando en $n" }, contentAlignment = Alignment.Center) {
            Text("$n", fontSize = 96.sp, fontWeight = FontWeight.Bold, color = Brand.white)
        }
        SecondaryButton("Cancelar", cancel, Modifier.width(220.dp))
    }
}

@Composable
private fun RecordingPanel(progress: Double, stop: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(Brand.red))
            Text("Grabando: haz la seña y baja las manos al terminar", style = MaterialTheme.typography.titleSmall, color = Brand.white)
        }
        LinearProgressIndicator(progress = { progress.toFloat() }, color = Brand.red, trackColor = Brand.stroke,
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().semantics { contentDescription = "Tiempo de la toma" })
        SecondaryButton("Detener", stop, Modifier.width(220.dp))
    }
}

@Composable
private fun BusyCard(text: String) = Card {
    CircularProgressIndicator(color = Brand.white)
    Text(text, style = MaterialTheme.typography.titleMedium, color = Brand.white)
}

@Composable
private fun ProblemCard(message: String, button: String = "Grabar de nuevo", action: () -> Unit) = Card {
    Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = Brand.red, modifier = Modifier.size(40.dp))
    Text(message, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, color = Brand.white)
    PrimaryButton(button, action)
}

/** Revisar la toma antes de enviarla. No hay video: se repite la figura de puntos tal como se enviará. */
@Composable
private fun ReviewPanel(draft: TakeDraft, m: RecordTakeController) = Card {
    Text("Revisa tu toma", style = MaterialTheme.typography.titleMedium, color = Brand.white)
    SkeletonReplay(draft.recording, draft.imageAspect, mirrored = draft.request.camera == CameraPosition.FRONT.raw,
        modifier = Modifier.heightIn(max = 220.dp))
    Text("Solo se envían estos puntos, nunca tu imagen · %.1f s".format(draft.metrics.durationMs / 1000.0),
        style = MaterialTheme.typography.bodySmall, color = Brand.muted, textAlign = TextAlign.Center)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SecondaryButton("Repetir", { m.retake() }, Modifier.weight(1f))
        PrimaryButton("Enviar toma", { m.send() }, Modifier.weight(1f))
    }
}

private val POSE_EDGES = listOf(11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16, 11 to 23, 12 to 24, 23 to 24,
    0 to 2, 2 to 7, 0 to 5, 5 to 8, 9 to 10)
private val HAND_EDGES = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 4, 0 to 5, 5 to 6, 6 to 7, 7 to 8, 5 to 9, 9 to 10, 10 to 11,
    11 to 12, 9 to 13, 13 to 14, 14 to 15, 15 to 16, 13 to 17, 17 to 18, 18 to 19, 19 to 20, 0 to 17)

/** Repite en bucle la figura de puntos de una toma (pose y manos), al ritmo en que se grabó. */
@Composable
fun SkeletonReplay(recording: KeypointRecording, imageAspect: Double, mirrored: Boolean, modifier: Modifier = Modifier) {
    var start by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(recording) {
        while (true) withFrameMillis { t -> if (start == 0L) start = t; now = t }
    }
    val total = recording.timestampsMs.lastOrNull() ?: 0.0
    Canvas(
        modifier.aspectRatio((1 / maxOf(imageAspect, 0.1)).toFloat()).clip(RoundedCornerShape(14.dp)).background(Brand.surface)
            .semantics { contentDescription = "Animación de los puntos de tu seña" },
    ) {
        if (recording.frames.isEmpty()) return@Canvas
        // Medio segundo de pausa al final de cada vuelta.
        val t = (now - start).toDouble() % (total + 500)
        val i = recording.timestampsMs.indexOfLast { it <= t }.coerceAtLeast(0)
        val v = recording.frames[i]
        fun pt(x: Float, y: Float) = Offset((if (mirrored) 1 - x else x) * size.width, y * size.height)
        fun draw(edges: List<Pair<Int, Int>>, offset: Int, stride: Int, color: Color, width: Float) {
            for ((a, b) in edges) {
                val ax = v[offset + a * stride]; val ay = v[offset + a * stride + 1]
                val bx = v[offset + b * stride]; val by = v[offset + b * stride + 1]
                if ((ax == 0f && ay == 0f) || (bx == 0f && by == 0f)) continue
                drawLine(color, pt(ax, ay), pt(bx, by), strokeWidth = width, cap = StrokeCap.Round)
            }
        }
        val d = density
        draw(POSE_EDGES, KeypointLayout.POSE_OFFSET, 4, if (recording.valid[i]) Brand.go else Brand.muted, 3 * d)
        draw(HAND_EDGES, KeypointLayout.LEFT_HAND_OFFSET, 3, Brand.white, 2 * d)
        draw(HAND_EDGES, KeypointLayout.RIGHT_HAND_OFFSET, 3, Brand.white, 2 * d)
    }
}

@Composable
private fun CompleteCard(m: RecordTakeController, done: () -> Unit) = Card {
    Icon(Icons.Filled.Verified, contentDescription = null, tint = Brand.go, modifier = Modifier.size(44.dp))
    Text("¡«${m.target.title}» completa!", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center, color = Brand.white)
    val s = m.lastProgress?.signers; val t = m.lastProgress?.target
    if (s != null && t != null) Text("Ya somos $s de $t personas para esta palabra.", textAlign = TextAlign.Center, color = Brand.white)
    if (m.takesQueued > 0) Text("${m.takesQueued} toma(s) se enviarán cuando haya conexión.", style = MaterialTheme.typography.bodySmall, color = Brand.muted)
    PrimaryButton("Listo", done)
    if (m.canRecordMore) SecondaryButton("Grabar otra toma (opcional)", { m.recordExtra() })
}
