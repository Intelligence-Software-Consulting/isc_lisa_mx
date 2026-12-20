package mx.com.iscit.lisamx.ui.contribute

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import mx.com.iscit.lisamx.core.contribution.ClipKind
import mx.com.iscit.lisamx.core.contribution.ContributionRules
import mx.com.iscit.lisamx.core.contribution.KeypointRecording
import mx.com.iscit.lisamx.core.contribution.LabelProgress
import mx.com.iscit.lisamx.core.contribution.TakeAutoStop
import mx.com.iscit.lisamx.core.contribution.TakeMetrics
import mx.com.iscit.lisamx.core.contribution.TakeProblem
import mx.com.iscit.lisamx.core.contribution.TakeQuality
import mx.com.iscit.lisamx.core.contribution.UploadOutcome
import mx.com.iscit.lisamx.core.contribution.UploadRequest
import mx.com.iscit.lisamx.core.framing.CameraPosition
import mx.com.iscit.lisamx.core.framing.FramingIssue
import mx.com.iscit.lisamx.core.framing.FramingState
import mx.com.iscit.lisamx.core.framing.FramingStateMachine
import mx.com.iscit.lisamx.core.inference.KeypointFrame
import mx.com.iscit.lisamx.data.AppConfig
import mx.com.iscit.lisamx.data.ContractStore
import mx.com.iscit.lisamx.data.ContributionStore
import mx.com.iscit.lisamx.platform.detection.FrameAnalysis
import kotlin.math.roundToInt

/** Qué se está grabando: una palabra del vocabulario o una palabra propuesta por la persona. */
sealed interface ContributionTarget {
    data class Word(override val label: String) : ContributionTarget
    data class Suggestion(val id: String, val word: String) : ContributionTarget

    val title: String get() = when (this) { is Word -> label.replace('_', ' '); is Suggestion -> word }
    val kind: ClipKind get() = if (this is Suggestion) ClipKind.SUGGESTION else ClipKind.VOCABULARY
    val label: String? get() = (this as? Word)?.label
    val suggestionId: String? get() = (this as? Suggestion)?.id
}

/** Toma aprobada por el control de calidad, esperando revisión. Solo contiene puntos: nunca existe video. */
class TakeDraft(
    val metrics: TakeMetrics,
    val recording: KeypointRecording,
    /** CSV con el formato de la tesis: es lo único que se sube. */
    val csv: ByteArray,
    /** Alto / ancho de la imagen analizada. */
    val imageAspect: Double,
    val request: UploadRequest,
)

/**
 * Mide el tamaño de los cuadros durante la toma SIN guardar imágenes: la proporción alto/ancho que
 * necesita el entrenamiento y si el teléfono giró a media toma. Réplica de `TakeFrameMonitor.swift`.
 */
class TakeFrameMonitor {
    data class Result(val width: Int, val height: Int, val rotated: Boolean, val cameraFrames: Int)

    private var active = false
    private var size: Pair<Int, Int>? = null
    private var rotated = false
    private var frames = 0

    @Synchronized fun start() { active = true; size = null; rotated = false; frames = 0 }

    @Synchronized fun append(width: Int, height: Int) {
        if (!active) return
        frames += 1
        val s = width to height
        val current = size
        if (current == null) size = s else if (current != s) rotated = true
    }

    @Synchronized fun finish(): Result? {
        active = false
        val s = size ?: return null
        return Result(s.first, s.second, rotated, frames)
    }

    @Synchronized fun cancel() { active = false }
}

sealed interface RecordPhase {
    data object Intro : RecordPhase
    data object Framing : RecordPhase
    data class Countdown(val n: Int) : RecordPhase
    data class Recording(val progress: Double) : RecordPhase
    data object Checking : RecordPhase
    data object Review : RecordPhase
    data object Sending : RecordPhase
    data class Problem(val message: String) : RecordPhase
    data object Complete : RecordPhase
    data class Error(val message: String) : RecordPhase
}

/**
 * Grabar una palabra: encuadre (misma guía que Reconocer) → cuenta 3-2-1 → toma de hasta 4 s que se corta
 * sola al bajar las manos → control de calidad → revisión → envío. MediaPipe procesa cada cuadro en el
 * teléfono y solo se guardan los puntos; la imagen se descarta al momento. La figura debe seguir en verde
 * toda la toma o se repite. Nada se sube sin que la persona lo revise y pulse «Enviar».
 * Réplica de `RecordTakeViewModel.swift`. Se usa desde el hilo principal.
 */
class RecordTakeController(
    val target: ContributionTarget,
    private val store: ContributionStore,
    contracts: ContractStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val rules: ContributionRules = store.rules
    val monitor = TakeFrameMonitor()

    var phase by mutableStateOf<RecordPhase>(RecordPhase.Intro); private set
    var framing by mutableStateOf<FramingState>(FramingState.Searching(FramingIssue.NO_PERSON)); private set
    var framingMessage by mutableStateOf(""); private set
    var draft by mutableStateOf<TakeDraft?>(null); private set
    /** Tomas aceptadas por el servidor para esta palabra. */
    var takesAccepted by mutableStateOf(0); private set
    /** Tomas guardadas en el teléfono que se enviarán cuando haya red. */
    var takesQueued by mutableStateOf(0); private set
    var lastProgress by mutableStateOf<LabelProgress?>(null); private set
    var notice by mutableStateOf<String?>(null); private set
    var position by mutableStateOf(CameraPosition.FRONT); private set
    var isLandscape by mutableStateOf(false); private set

    /** Vibración: true = éxito, false = aviso, null = tic de la cuenta regresiva. */
    var onHaptic: ((Boolean?) -> Unit)? = null

    private val framingMachine = FramingStateMachine(contracts.framing).apply { camera = CameraPosition.FRONT }
    private var autoStop = makeAutoStop()
    private var frames = mutableListOf<KeypointFrame>()
    private var recordingStart: Double? = null
    private var offFrameFrames = 0
    private var countdownJob: Job? = null
    private var maxTimer: Job? = null

    /** Un margen bajo el máximo del servidor. */
    private val recordingLimit: Double get() = rules.maxDurationMs / 1000.0 - 0.25

    val takesTotal: Int get() = takesAccepted + takesQueued
    val minTakes: Int get() = rules.minTakesPerLabel
    val canRecordMore: Boolean get() = takesTotal < rules.maxTakesPerLabel

    init {
        takesAccepted = when (target) {
            is ContributionTarget.Word -> store.myTakes(target.label)
            is ContributionTarget.Suggestion -> store.myTakesSuggestion(target.id)
        }
        if (takesAccepted >= rules.maxTakesPerLabel) phase = RecordPhase.Complete
        framingMessage = framingMachine.message
    }

    private fun makeAutoStop() = TakeAutoStop(rules.minDurationMs / 1000.0 + 0.1, rules.maxDurationMs / 1000.0 - 0.25)

    fun fail(message: String) { phase = RecordPhase.Error(message) }

    /** Frontal: la persona se graba a sí misma. Trasera: alguien más le sostiene el teléfono. */
    fun switchCamera(): Boolean {
        if (phase != RecordPhase.Framing && phase != RecordPhase.Intro) return false
        stopTimers()
        position = if (position == CameraPosition.FRONT) CameraPosition.BACK else CameraPosition.FRONT
        framingMachine.camera = position
        framingMachine.reset()
        framing = framingMachine.state
        framingMessage = framingMachine.message
        return true
    }

    fun beginFraming() {
        if (phase != RecordPhase.Intro && phase !is RecordPhase.Problem) return
        draft = null
        phase = if (canRecordMore) RecordPhase.Framing else RecordPhase.Complete
    }

    /** Cuenta regresiva y toma. */
    fun startTake() {
        if (phase != RecordPhase.Framing || !framing.isReady || !canRecordMore) return
        notice = null
        countdownJob = scope.launch {
            for (n in 3 downTo 1) {
                phase = RecordPhase.Countdown(n)
                onHaptic?.invoke(null)
                delay(1000)
            }
            if (isActive) beginRecording()
        }
    }

    fun cancelCountdown() {
        countdownJob?.cancel()
        if (phase is RecordPhase.Countdown) phase = RecordPhase.Framing
    }

    private fun beginRecording() {
        frames = mutableListOf()
        recordingStart = null
        offFrameFrames = 0
        autoStop = makeAutoStop()
        monitor.start()
        phase = RecordPhase.Recording(0.0)
        onHaptic?.invoke(true)
        maxTimer = scope.launch {
            // Respaldo por si el detector no entrega cuadros: corta al máximo de todas formas.
            delay((recordingLimit * 1000).toLong())
            if (phase is RecordPhase.Recording) finishTake()
        }
    }

    fun stopTakeManually() { if (phase is RecordPhase.Recording) finishTake() }

    /** Llega en el hilo de análisis; se pasa al principal. */
    fun post(a: FrameAnalysis) { scope.launch { handle(a) } }

    private fun handle(a: FrameAnalysis) {
        isLandscape = a.observation.isLandscape
        framing = framingMachine.update(a.observation)
        framingMessage = framingMachine.message
        if (phase !is RecordPhase.Recording) return
        val kp = a.keypoints ?: return
        // La figura debe seguir en verde: si sale, se corta y se pide repetir.
        if (!framing.isReady) {
            offFrameFrames += 1
            finishTake()
            return
        }
        val start = recordingStart ?: kp.timestamp.also { recordingStart = it }
        if (kp.timestamp < start) return
        frames += kp
        val elapsed = kp.timestamp - start
        phase = RecordPhase.Recording(minOf(1.0, elapsed / recordingLimit))
        val aspect = if (a.observation.isLandscape) 9f / 16f else 16f / 9f
        if (autoStop.update(kp.values, elapsed, aspect)) finishTake()
    }

    private fun finishTake() {
        if (phase !is RecordPhase.Recording) return
        maxTimer?.cancel()
        phase = RecordPhase.Checking
        val capture = monitor.finish()
        val kept = frames.toList()
        frames = mutableListOf()
        val first = kept.firstOrNull(); val last = kept.lastOrNull()
        if (capture == null || first == null || last == null) {
            onHaptic?.invoke(false)
            phase = RecordPhase.Problem(if (offFrameFrames > 0) TakeProblem.LEFT_FRAME.message else "No se detectó a nadie durante la toma. Intenta de nuevo.")
            return
        }
        val metrics = TakeMetrics(
            durationMs = ((last.timestamp - first.timestamp) * 1000).roundToInt(),
            analyzedFrames = kept.size, poseFrames = kept.count { it.hasPose },
            admissibleFrames = kept.count { it.isAdmissible }, offFrameFrames = offFrameFrames,
        )
        val problems = TakeQuality.problems(metrics, rules).toMutableList()
        if (capture.rotated) problems.add(0, TakeProblem.ROTATED)
        problems.firstOrNull()?.let {
            onHaptic?.invoke(false)
            phase = RecordPhase.Problem(it.message)
            return
        }
        val recording = KeypointRecording(kept, first.timestamp, takesTotal + 1, target.label ?: target.suggestionId ?: "")
        val request = UploadRequest(
            kind = target.kind, label = target.label, suggestionId = target.suggestionId,
            durationMs = metrics.durationMs, fps = (metrics.fps * 100).roundToInt() / 100.0,
            validFrameRatio = (metrics.validFrameRatio * 1000).roundToInt() / 1000.0,
            device = AppConfig.deviceModel, appVersion = AppConfig.appVersion,
            imageWidth = capture.width, imageHeight = capture.height, camera = position.raw,
        )
        draft = TakeDraft(metrics, recording, recording.csvBytes(),
            if (capture.width > 0) capture.height.toDouble() / capture.width else 9.0 / 16.0, request)
        phase = RecordPhase.Review
    }

    /** La persona revisó la toma y quiere enviarla. */
    fun send() {
        val d = draft ?: return
        if (phase != RecordPhase.Review) return
        phase = RecordPhase.Sending
        scope.launch {
            val outcome = store.submit(d.request, d.csv)
            draft = null
            when (outcome) {
                is UploadOutcome.Accepted -> {
                    takesAccepted = outcome.result.myTakes ?: (takesAccepted + 1)
                    lastProgress = outcome.result.progress
                    notice = "Toma $takesTotal enviada. ¡Gracias!"
                }
                is UploadOutcome.Queued -> {
                    takesQueued += 1
                    notice = "Toma $takesTotal guardada. ${outcome.message}"
                }
                is UploadOutcome.Discarded -> {
                    phase = RecordPhase.Problem(outcome.message)
                    return@launch
                }
            }
            onHaptic?.invoke(true)
            framingMachine.reset()
            framing = framingMachine.state
            phase = if (takesTotal >= minTakes) RecordPhase.Complete else RecordPhase.Framing
        }
    }

    /** Descarta la toma revisada y vuelve a grabar. */
    fun retake() {
        draft = null
        phase = if (canRecordMore) RecordPhase.Framing else RecordPhase.Complete
    }

    /** Después de completar, grabar tomas extra (hasta el máximo). */
    fun recordExtra() { if (canRecordMore) phase = RecordPhase.Framing }

    private fun stopTimers() {
        countdownJob?.cancel(); maxTimer?.cancel(); monitor.cancel()
    }

    fun dispose() { stopTimers(); scope.cancel() }
}
