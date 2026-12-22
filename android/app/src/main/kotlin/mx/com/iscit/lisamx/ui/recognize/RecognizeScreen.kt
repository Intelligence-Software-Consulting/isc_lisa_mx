package mx.com.iscit.lisamx.ui.recognize

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mx.com.iscit.lisamx.core.framing.CameraPosition
import mx.com.iscit.lisamx.core.framing.FramingState
import mx.com.iscit.lisamx.core.framing.SilhouetteGeometry
import mx.com.iscit.lisamx.core.recognition.PracticeEvaluator
import mx.com.iscit.lisamx.core.recognition.RecognitionFailure
import mx.com.iscit.lisamx.core.recognition.RecognitionPhase
import mx.com.iscit.lisamx.core.feedback.FeedbackClient
import mx.com.iscit.lisamx.core.feedback.FeedbackDraft
import mx.com.iscit.lisamx.data.AppConfig
import mx.com.iscit.lisamx.data.FeatureFlags
import mx.com.iscit.lisamx.data.RecognitionModelChoice
import mx.com.iscit.lisamx.data.RecognitionBackend
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.platform.camera.CameraController
import mx.com.iscit.lisamx.ui.components.ImmersiveCameraWindow
import mx.com.iscit.lisamx.ui.components.LockOrientation
import mx.com.iscit.lisamx.ui.components.PrimaryButton
import mx.com.iscit.lisamx.ui.components.RoundIconButton
import mx.com.iscit.lisamx.ui.components.SecondaryButton
import mx.com.iscit.lisamx.ui.components.isScreenReaderOn
import mx.com.iscit.lisamx.ui.components.lisaHaptic
import mx.com.iscit.lisamx.ui.theme.Brand

/**
 * Reconocer (modo intérprete, cámara trasera) o «Practica una seña» si `practiceTargetIndex` no es null.
 * Réplica de `ios/Features/Recognize/RecognizeView.swift`.
 */
@Composable
fun RecognizeScreen(practiceTargetIndex: Int?, onClose: () -> Unit) {
    val container = rememberContainer()
    val contracts = container.contracts
    val settings = container.settings
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val practiceTarget = practiceTargetIndex?.let { contracts.labels[it] }
    val modelChoice = settings.recognitionModel
    /** Frase terminada esperando que la persona marque ✓/✗. */
    var feedback by remember { mutableStateOf<FeedbackDraft?>(null) }
    feedback?.let { d ->
        val modelId = remember(modelChoice) {
            RecognitionBackend.bundledModelId(context, modelChoice)
                ?: if (modelChoice == RecognitionModelChoice.V46) contracts.model.model.id else modelChoice.raw
        }
        FeedbackDialog(d, onChange = { feedback = it }, onDismiss = { feedback = null }, onSend = { f ->
            val payload = f.feedback(modelId, AppConfig.appVersion)
            // Sin red, se pierde: no bloquea a nadie.
            if (payload != null) container.appScope.launch { runCatching { FeedbackClient(AppConfig.apiBaseUrl).send(payload) } }
            feedback = null
        })
    }

    // Horizontal preferida y vertical con aviso; el v46 solo en horizontal.
    val portraitOK = contracts.framing.orientation.allowPortrait && !modelChoice.requiresLandscape
    LockOrientation(if (portraitOK) ActivityInfo.SCREEN_ORIENTATION_SENSOR else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    ImmersiveCameraWindow()

    // En práctica la persona signa sola: arranca con la frontal sin tocar la preferencia general.
    var practiceCamera by remember { mutableStateOf(CameraPosition.FRONT) }
    val cameraPosition = if (practiceTarget == null) settings.cameraPosition else practiceCamera
    val previewMirrored = cameraPosition == CameraPosition.FRONT && settings.mirrorPreview

    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var permissionAsked by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it; permissionAsked = true
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER // sin recorte: la silueta coincide con la imagen
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE // permite quitar el espejo de la frontal
        }
    }

    // Se recrea al cambiar de cámara o de modelo.
    var controller by remember { mutableStateOf<RecognizeController?>(null) }
    DisposableEffect(cameraPosition, modelChoice) {
        var disposed = false
        var created: RecognizeController? = null
        val job = scope.launch {
            val backend = withContext(Dispatchers.IO) { RecognitionBackend.make(context, contracts, modelChoice) }
            if (disposed) { backend.analyzer.close(); return@launch }
            val cam = CameraController(context, backend.analyzer, cameraPosition)
            val c = RecognizeController(contracts, backend, settings.manualMode, cameraPosition, practiceTarget, cam)
            var lastAnnouncement = 0L
            c.onHaptic = { ok ->
                if (settings.haptics) view.lisaHaptic(ok)
            }
            c.onAnnounce = { text, urgent ->
                if (context.isScreenReaderOn()) {
                    val now = System.currentTimeMillis()
                    val gap = (contracts.framing.timing.announcementMinIntervalSeconds * 1000).toLong()
                    if (urgent || now - lastAnnouncement >= gap) { lastAnnouncement = now; view.announceForAccessibility(text) }
                }
            }
            created = c
            controller = c
        }
        onDispose {
            disposed = true
            job.cancel()
            created?.dispose()
            controller = null
        }
    }

    // Permiso y arranque de la cámara.
    val c = controller
    LaunchedEffect(c, hasPermission) {
        if (c == null) return@LaunchedEffect
        if (!hasPermission) {
            if (!permissionAsked) permissionLauncher.launch(Manifest.permission.CAMERA) else c.permissionDenied()
            return@LaunchedEffect
        }
        c.permissionGranted()
        try {
            c.camera.start(lifecycleOwner, previewView, CameraController.displayRotation(context))
            c.cameraStarted()
        } catch (e: Exception) {
            c.cameraFailed()
        }
    }
    LaunchedEffect(hasPermission, permissionAsked) { if (!hasPermission && permissionAsked) controller?.permissionDenied() }

    // Al girar: la imagen analizada se mantiene nivelada.
    val configuration = LocalConfiguration.current
    LaunchedEffect(configuration.orientation, c) { c?.camera?.setRotation(CameraController.displayRotation(context)) }
    LaunchedEffect(settings.manualMode, c) { c?.setManualMode(settings.manualMode) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize().semantics {
                contentDescription = if (cameraPosition == CameraPosition.BACK) "Vista de la cámara trasera" else "Vista de la cámara frontal"
            },
            // PreviewView espeja siempre la frontal; si el espejo está apagado se deshace aquí.
            update = { it.scaleX = if (cameraPosition == CameraPosition.FRONT && !previewMirrored) -1f else 1f },
        )
        if (c == null) {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
            return@Box
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val landscape = maxWidth > maxHeight
            if (settings.showSilhouette && !settings.manualMode && (landscape || contracts.framing.orientation.allowPortrait)) {
                SilhouetteOverlay(
                    style = SilhouetteStyle.of(c.framing), mirrored = previewMirrored, landscape = landscape,
                    geometry = if (landscape) SilhouetteGeometry.landscape(contracts.model.camera.framingReference)
                    else SilhouetteGeometry.portrait(contracts.framing.portrait.geometry),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val phase = c.phase
            if (phase is RecognitionPhase.Error) {
                ErrorPanel(phase.failure, onOpenSettings = {
                    context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }, onClose = onClose, modifier = Modifier.align(Alignment.Center))
            } else {
                Overlays(
                    c, portrait = !landscape, practice = practiceTarget != null,
                    portraitWarning = contracts.framing.orientation.portraitWarningEs,
                    showDiagnostics = settings.showDiagnostics, manualMode = settings.manualMode,
                    cameraPosition = cameraPosition,
                    onClose = onClose,
                    onFinishPhrase = {
                        val d = c.finishPhrase()
                        if (settings.askFeedback) feedback = d
                    },
                    onTogglePause = {
                        val resumed = c.togglePause()
                        scope.launch {
                            if (resumed) runCatching { c.camera.start(lifecycleOwner, previewView, CameraController.displayRotation(context)) }
                            else c.camera.stop()
                        }
                    },
                    onSwitchCamera = {
                        val next = if (cameraPosition == CameraPosition.BACK) CameraPosition.FRONT else CameraPosition.BACK
                        if (practiceTarget == null) settings.cameraPosition = next else practiceCamera = next
                    },
                )
            }
        }
    }
}

@Composable
private fun Overlays(
    c: RecognizeController, portrait: Boolean, practice: Boolean, portraitWarning: String,
    showDiagnostics: Boolean, manualMode: Boolean, cameraPosition: CameraPosition,
    onClose: () -> Unit, onTogglePause: () -> Unit, onSwitchCamera: () -> Unit,
    onFinishPhrase: () -> Unit,
) {
    val style = bannerStyle(c, manualMode)
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            RoundIconButton(Icons.Filled.Close, "Cerrar", onClose)
            Spacer(Modifier.weight(1f))
            if (!portrait) { StatusBanner(c.message, style, Modifier.weight(6f, fill = false)); Spacer(Modifier.weight(1f)) }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RoundIconButton(if (c.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    if (c.isPaused) "Reanudar cámara" else "Pausar cámara", onTogglePause)
                RoundIconButton(Icons.Filled.Cameraswitch,
                    if (cameraPosition == CameraPosition.BACK) "Cambiar a cámara frontal para practicar" else "Cambiar a cámara trasera, modo intérprete",
                    onSwitchCamera)
            }
        }
        if (portrait) {
            // En vertical no cabe el mensaje entre los botones: va en su propia fila.
            StatusBanner(c.message, style, Modifier.align(Alignment.CenterHorizontally))
            if (!practice) PortraitWarning(portraitWarning, Modifier.align(Alignment.CenterHorizontally))
        }
        Spacer(Modifier.weight(1f))
        if (showDiagnostics) {
            val d = c.diagnostics
            Text(
                "%.0f FPS · %.1f ms · %s".format(d.fps, d.latencyMs, d.lastTop),
                fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Color.White,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(6.dp)
                    .semantics { contentDescription = "Diagnóstico: ${d.fps.toInt()} cuadros por segundo" },
            )
        }
        if (practice) PracticePanel(c, Modifier.align(Alignment.CenterHorizontally))
        else {
            // 22-dic: las candidatas en vivo mostraban palabras «previas»; solo con el diagnóstico activado.
            if (showDiagnostics && c.candidates.isNotEmpty()) CandidatesRow(c.candidates)
            ResultPanel(c, onFinishPhrase)
        }
    }
}

enum class BannerStyle { GUIDANCE, PROGRESS, READY, WARNING }

private fun bannerStyle(c: RecognizeController, manualMode: Boolean): BannerStyle = when (c.phase) {
    RecognitionPhase.Ready -> if (!manualMode) BannerStyle.READY else BannerStyle.GUIDANCE
    is RecognitionPhase.Capture, is RecognitionPhase.Result -> BannerStyle.READY
    RecognitionPhase.Uncertain, is RecognitionPhase.Error -> BannerStyle.WARNING
    else -> if (c.framing is FramingState.Stabilizing) BannerStyle.PROGRESS else BannerStyle.GUIDANCE
}

/** Mensaje de una línea. El estado se comunica con icono + texto, no solo con color. */
@Composable
fun StatusBanner(text: String, style: BannerStyle, modifier: Modifier = Modifier) {
    val icon = when (style) {
        BannerStyle.GUIDANCE -> Icons.Filled.Accessibility
        BannerStyle.PROGRESS -> Icons.Filled.HourglassTop
        BannerStyle.READY -> Icons.Filled.CheckCircle
        BannerStyle.WARNING -> Icons.Filled.Warning
    }
    val ready = style == BannerStyle.READY
    Row(
        modifier.heightIn(min = 52.dp).clip(CircleShape)
            .background(if (ready) Brand.goStrong else Color.Black.copy(alpha = 0.65f))
            .then(if (ready) Modifier else Modifier.border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape))
            .padding(horizontal = 18.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White)
        Spacer(Modifier.width(10.dp))
        Text(text, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PortraitWarning(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.65f))
            .border(1.5.dp, Brand.red, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.ScreenRotation, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Las 3 palabras más probables en este momento, con su probabilidad. */
@Composable
private fun CandidatesRow(candidates: List<RecognizeController.CandidateItem>) {
    Row(
        Modifier.horizontalScroll(rememberScrollState())
            .semantics(mergeDescendants = true) { contentDescription = "Posibles señas: " + candidates.joinToString(", ") { it.label } },
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Quizá", color = Brand.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        candidates.forEach { cand ->
            Row(
                Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(cand.label, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Spacer(Modifier.width(4.dp))
                Text("${Math.round(cand.probability * 100)} %", color = Brand.muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ResultPanel(c: RecognizeController, onFinishPhrase: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        val p = c.phase
        if (p is RecognitionPhase.Capture) {
            LinearProgressIndicator(progress = { p.progress.toFloat() }, color = Brand.red, trackColor = Color.White.copy(alpha = 0.2f),
                modifier = Modifier.widthIn(max = 280.dp).fillMaxWidth().semantics { contentDescription = "Capturando seña" })
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (c.isSimulated) {
                Text("SIMULACIÓN", color = Brand.red, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.border(1.5.dp, Brand.red, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp)
                        .semantics { contentDescription = "Resultados simulados de demostración" })
            }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                c.tokens.forEach { t ->
                    Text(t, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
                        modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
            if (c.lastResult != null) {
                OutlinedButton(onClick = onFinishPhrase,
                    modifier = Modifier.semantics { contentDescription = "Nueva frase. Podrás marcar qué palabras acertó LISA." }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color.White)
                    Spacer(Modifier.width(6.dp)); Text("Nueva frase", color = Color.White)
                }
            }
        }
        if (FeatureFlags.SPEECH) { /* "Escuchar" oculto por decisión del 15-dic. */ }
    }
}

/** Modo práctica: palabra objetivo, avance del intento, resultado y marcador. */
@Composable
private fun PracticePanel(c: RecognizeController, modifier: Modifier = Modifier) {
    val outcome: Triple<androidx.compose.ui.graphics.vector.ImageVector, String, Color>? = when (val v = c.practiceOutcome) {
        is PracticeEvaluator.Verdict.Perfect -> Triple(Icons.Filled.Verified, "¡Muy bien!", Brand.goStrong)
        is PracticeEvaluator.Verdict.Close -> Triple(Icons.Filled.ThumbUp, "¡Casi! Quedó en el lugar ${v.rank}", Brand.goStrong.copy(alpha = 0.75f))
        is PracticeEvaluator.Verdict.TryAgain -> Triple(Icons.Filled.Refresh, "Intenta de nuevo", Brand.red)
        PracticeEvaluator.Verdict.Pending -> null
    }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Practica", color = Brand.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(c.practiceTarget?.displayName ?: "", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            AnimatedVisibility(outcome != null) {
                outcome?.let { (icon, text, color) ->
                    Row(Modifier.clip(CircleShape).background(color).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, contentDescription = null, tint = Color.White)
                        Spacer(Modifier.width(6.dp)); Text(text, color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (outcome == null && c.practiceProgress > 0) {
                LinearProgressIndicator(progress = { c.practiceProgress.toFloat() }, color = Brand.red,
                    modifier = Modifier.width(120.dp).semantics { contentDescription = "Intento en curso" })
            }
            val s = c.practiceStats
            if (s.attempts > 0) {
                Text("${s.perfect + s.close}/${s.attempts}", color = Color.White, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 6.dp)
                        .semantics { contentDescription = "${s.perfect + s.close} aciertos de ${s.attempts} intentos" })
            }
        }
        if (c.isSimulated) Text("SIMULACIÓN", color = Brand.red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ErrorPanel(failure: RecognitionFailure, onOpenSettings: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.widthIn(max = 420.dp).padding(24.dp).clip(RoundedCornerShape(24.dp)).background(Color.Black.copy(alpha = 0.85f)).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(if (failure == RecognitionFailure.CameraDenied) Icons.Filled.VideocamOff else Icons.Filled.Warning, null,
            tint = Color.White, modifier = Modifier.size(44.dp))
        Text(RecognizeController.failureText(failure), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (failure == RecognitionFailure.CameraDenied) {
            Text("LISA Mx solo usa la cámara en tu dispositivo y no graba video.", color = Brand.muted, textAlign = TextAlign.Center)
            PrimaryButton("Abrir Ajustes", onOpenSettings)
        }
        SecondaryButton("Cerrar", onClose)
    }
}

/**
 * Al terminar una frase: la persona marca cada palabra como acertada o no.
 * Opcional y anónimo: solo se envía la palabra, si acertó y la versión del modelo.
 */
@Composable
private fun FeedbackDialog(draft: FeedbackDraft, onChange: (FeedbackDraft) -> Unit, onDismiss: () -> Unit, onSend: (FeedbackDraft) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿LISA acertó?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                draft.words.forEach { w ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(w.displayName, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                        val ok = w.mark == FeedbackDraft.Mark.CORRECT
                        val bad = w.mark == FeedbackDraft.Mark.WRONG
                        IconButton(onClick = { onChange(draft.mark(w.id, FeedbackDraft.Mark.CORRECT)) },
                            modifier = Modifier.semantics { contentDescription = "${w.displayName}: acertó" + if (ok) ", marcado" else "" }) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = if (ok) Brand.go else Color.Gray.copy(alpha = 0.4f), modifier = Modifier.size(32.dp))
                        }
                        IconButton(onClick = { onChange(draft.mark(w.id, FeedbackDraft.Mark.WRONG)) },
                            modifier = Modifier.semantics { contentDescription = "${w.displayName}: no acertó" + if (bad) ", marcado" else "" }) {
                            Icon(Icons.Filled.Cancel, contentDescription = null, tint = if (bad) Brand.red else Color.Gray.copy(alpha = 0.4f), modifier = Modifier.size(32.dp))
                        }
                    }
                }
                Text("Nos ayuda a saber qué palabras reconoce bien LISA y a premiar a quienes las enseñaron. Solo enviamos la palabra y si acertó; nunca imágenes ni datos tuyos.",
                    fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onSend(draft) }, enabled = draft.markedCount > 0) { Text("Enviar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Ahora no") } },
    )
}
