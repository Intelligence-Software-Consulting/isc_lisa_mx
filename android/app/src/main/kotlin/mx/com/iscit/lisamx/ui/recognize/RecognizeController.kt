package mx.com.iscit.lisamx.ui.recognize

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mx.com.iscit.lisamx.core.contract.LabelSet
import mx.com.iscit.lisamx.core.feedback.FeedbackDraft
import mx.com.iscit.lisamx.core.framing.BodyObservation
import mx.com.iscit.lisamx.core.framing.CameraPosition
import mx.com.iscit.lisamx.core.framing.FramingState
import mx.com.iscit.lisamx.core.framing.FramingStateMachine
import mx.com.iscit.lisamx.core.inference.KeypointFrame
import mx.com.iscit.lisamx.core.inference.ModelInput
import mx.com.iscit.lisamx.core.inference.ModelOutput
import mx.com.iscit.lisamx.core.recognition.CandidateTracker
import mx.com.iscit.lisamx.core.recognition.PracticeEvaluator
import mx.com.iscit.lisamx.core.recognition.RecognitionEvent
import mx.com.iscit.lisamx.core.recognition.RecognitionFailure
import mx.com.iscit.lisamx.core.recognition.RecognitionFlow
import mx.com.iscit.lisamx.core.recognition.RecognitionPhase
import mx.com.iscit.lisamx.core.recognition.RecognitionPipeline
import mx.com.iscit.lisamx.data.ContractStore
import mx.com.iscit.lisamx.data.RecognitionBackend
import mx.com.iscit.lisamx.platform.camera.CameraController
import mx.com.iscit.lisamx.platform.detection.FrameAnalysis

/**
 * Orquesta cámara → guía de encuadre → ventana de 30 cuadros → motor → decisión.
 * Réplica de `ios/Features/Recognize/RecognizeViewModel.swift`. Todo el estado vive en el hilo principal.
 */
class RecognizeController(
    private val contracts: ContractStore,
    val backend: RecognitionBackend,
    manualMode: Boolean,
    val cameraPosition: CameraPosition,
    val practiceTarget: LabelSet.Label?,
    val camera: CameraController,
) {
    data class CandidateItem(val index: Int, val label: String, val probability: Float)
    data class PracticeStats(val attempts: Int = 0, val perfect: Int = 0, val close: Int = 0)
    data class Diagnostics(val fps: Double = 0.0, val latencyMs: Double = 0.0, val lastTop: String = "")

    // Estado visible
    var phase: RecognitionPhase by mutableStateOf(RecognitionPhase.Permission); private set
    var framing: FramingState by mutableStateOf(FramingState.Searching(mx.com.iscit.lisamx.core.framing.FramingIssue.NO_PERSON)); private set
    var message: String by mutableStateOf(""); private set
    var tokens: List<String> by mutableStateOf(emptyList()); private set
    /** Ids de etiqueta de `tokens`, en el mismo orden (para la calificación ✓/✗). */
    private var tokenLabels: List<String> = emptyList()
    var lastResult: Pair<String, Float>? by mutableStateOf(null); private set
    var captureProgress: Double by mutableDoubleStateOf(0.0); private set
    var candidates: List<CandidateItem> by mutableStateOf(emptyList()); private set
    var diagnostics: Diagnostics by mutableStateOf(Diagnostics()); private set
    var practiceOutcome: PracticeEvaluator.Verdict by mutableStateOf(PracticeEvaluator.Verdict.Pending); private set
    var practiceProgress: Double by mutableDoubleStateOf(0.0); private set
    var practiceStats: PracticeStats by mutableStateOf(PracticeStats()); private set
    var isLandscape: Boolean by mutableStateOf(true); private set
    val isSimulated: Boolean get() = !backend.isReal

    /** Para vibrar y anunciar con TalkBack; los pone la pantalla. */
    var onHaptic: ((success: Boolean) -> Unit)? = null
    var onAnnounce: ((String, urgent: Boolean) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val framingMachine = FramingStateMachine(contracts.framing).also { it.camera = cameraPosition }
    private val flow = RecognitionFlow(manualMode)
    private val pipeline = RecognitionPipeline(contracts.model)
    private val candidateTracker = CandidateTracker(contracts.model.decision.voteWindow)
    private var practice: PracticeEvaluator? = practiceTarget?.let { PracticeEvaluator(it.index) }
    private var inferenceInFlight = false
    private var resultJob: Job? = null
    private var practiceResultJob: Job? = null
    private var simulatedCaptureSeconds = 0.0
    private var lastObservationTime: Double? = null

    private fun label(i: Int) = contracts.labels[i]?.displayName ?: "#$i"

    // Ciclo de vida

    fun permissionDenied() = apply(RecognitionEvent.PermissionDenied)
    fun permissionGranted() = apply(RecognitionEvent.PermissionGranted)

    fun cameraStarted() {
        camera.onAnalysis = { a -> scope.launch { handle(a) } }
        scope.launch { runCatching { backend.engine.warmUp() } }
        apply(RecognitionEvent.CameraStarted)
    }

    fun cameraFailed() = apply(RecognitionEvent.CameraFailed(RecognitionFailure.CameraUnavailable))

    fun dispose() {
        camera.onAnalysis = null
        camera.release()
        scope.cancel()
    }

    val isPaused: Boolean get() = phase is RecognitionPhase.Paused

    /** Pausa o reanuda; la pantalla detiene o vuelve a ligar la cámara. */
    fun togglePause(): Boolean {
        return if (isPaused) {
            framingMachine.reset(); pipeline.reset()
            apply(RecognitionEvent.Resume)
            true
        } else {
            apply(RecognitionEvent.Pause)
            false
        }
    }

    fun setManualMode(on: Boolean) { flow.manualMode = on }

    fun clearTokens() {
        pipeline.reset(keepTokens = false)
        tokens = emptyList(); tokenLabels = emptyList(); lastResult = null
    }

    /** Termina la frase: devuelve sus palabras para calificarlas (solo con el modelo real) y la borra. */
    fun finishPhrase(): FeedbackDraft? {
        val draft = if (isSimulated || tokenLabels.isEmpty()) null else FeedbackDraft.of(tokenLabels.zip(tokens))
        clearTokens()
        return draft
    }

    // Cuadros

    private fun handle(analysis: FrameAnalysis) {
        if (!phase.acceptsFrames) return
        val obs = analysis.observation
        isLandscape = obs.isLandscape
        val wasReady = framing.isReady
        framing = framingMachine.update(obs)
        if (framing.isReady != wasReady) {
            apply(RecognitionEvent.FramingChanged(framing.isReady))
            if (framing.isReady) onHaptic?.invoke(true)
            // Contrato: al perder el encuadre se vacía la ventana.
            if (!framing.isReady && !flow.manualMode) pipeline.reset()
        }
        diagnostics = diagnostics.copy(fps = camera.effectiveFps)
        val canCapture = phase is RecognitionPhase.Ready || phase is RecognitionPhase.Capture || phase is RecognitionPhase.Result ||
            phase is RecognitionPhase.Uncertain || phase is RecognitionPhase.Inference
        if (canCapture) {
            val kp = analysis.keypoints
            if (kp != null && backend.isReal) handleReal(kp) else handleSimulated(obs)
        }
        updateMessage()
    }

    private fun aspect() = if (isLandscape) 9f / 16f else 16f / 9f

    /** Flujo real y continuo del contrato. */
    private fun handleReal(frame: KeypointFrame) {
        pipeline.imageAspect = aspect()
        val action = pipeline.ingest(frame)
        if (pipeline.isIdle && candidates.isNotEmpty()) resetCandidates()
        when (action) {
            RecognitionPipeline.FrameAction.None -> {
                captureProgress = pipeline.captureProgress
                if ((phase is RecognitionPhase.Ready && captureProgress > 0) || phase is RecognitionPhase.Capture) {
                    apply(RecognitionEvent.CaptureProgress(captureProgress))
                }
            }
            is RecognitionPipeline.FrameAction.EpisodeEnded -> {
                // Se bajaron las manos: una sola decisión por seña (22-dic).
                resetCandidates()
                if (practice == null) handleDecision(action.decision)
            }
            is RecognitionPipeline.FrameAction.Reset -> {
                captureProgress = 0.0
                resetCandidates()
                if (practice == null) handleDecision(action.decision)
                if (practiceResultJob == null) { practice?.reset(); practiceProgress = 0.0 }
            }
            is RecognitionPipeline.FrameAction.Infer -> {
                captureProgress = 1.0
                // Búfer acotado: si el motor sigue ocupado, se descarta esta ventana (llega otra en 2 cuadros).
                if (inferenceInFlight) return
                inferenceInFlight = true
                val input: ModelInput = action.input.withImageAspect(aspect())
                scope.launch {
                    try {
                        val out = backend.engine.predict(input)
                        diagnostics = diagnostics.copy(
                            latencyMs = out.latencySeconds * 1000,
                            lastTop = out.top?.let { "${label(it.index)} ${(it.probability * 100).toInt()} %" } ?: "",
                        )
                        updateCandidates(out)
                        if (practice != null) handlePractice(out) else handleDecision(pipeline.handle(out))
                    } catch (e: Exception) {
                        apply(RecognitionEvent.EngineFailed(e.message ?: e.toString()))
                    } finally {
                        inferenceInFlight = false
                    }
                }
            }
        }
    }

    private fun updateCandidates(out: ModelOutput) {
        candidateTracker.ingest(out)
        candidates = candidateTracker.top(3).map { CandidateItem(it.index, label(it.index), it.probability) }
    }

    private fun resetCandidates() { candidateTracker.reset(); candidates = emptyList() }

    /** Práctica: solo se verifica la palabra elegida. El resultado se muestra 2.5 s y empieza otro intento. */
    private fun handlePractice(out: ModelOutput) {
        val p = practice ?: return
        if (practiceResultJob != null) return
        val verdict = p.ingest(out)
        practiceProgress = p.progress
        if (verdict == PracticeEvaluator.Verdict.Pending) return
        practiceOutcome = verdict
        practiceStats = practiceStats.copy(
            attempts = practiceStats.attempts + 1,
            perfect = practiceStats.perfect + if (verdict is PracticeEvaluator.Verdict.Perfect) 1 else 0,
            close = practiceStats.close + if (verdict is PracticeEvaluator.Verdict.Close) 1 else 0,
        )
        onHaptic?.invoke(verdict !is PracticeEvaluator.Verdict.TryAgain)
        updateMessage()
        practiceResultJob = scope.launch {
            delay(2500)
            practiceOutcome = PracticeEvaluator.Verdict.Pending
            practice?.reset()
            practiceProgress = 0.0
            pipeline.reset()
            resetCandidates()
            practiceResultJob = null
            updateMessage()
        }
    }

    private fun handleDecision(d: RecognitionPipeline.Decision) {
        when (d) {
            is RecognitionPipeline.Decision.Accepted -> {
                lastResult = label(d.index) to d.probability
                tokens = pipeline.policy.tokens.map { label(it) }
                tokenLabels = pipeline.policy.tokens.map { contracts.labels[it]?.id ?: "#$it" }
                apply(RecognitionEvent.Accepted(d.index, d.probability))
                onHaptic?.invoke(true)
                scheduleReturnToReady()
            }
            RecognitionPipeline.Decision.Uncertain -> {
                apply(RecognitionEvent.NoConsensus)
                scheduleReturnToReady()
            }
            else -> {}
        }
    }

    /** Modo simulado (faltan modelos): la captura avanza con cuadros "admisibles" según la guía. */
    private fun handleSimulated(obs: BodyObservation) {
        val dt = lastObservationTime?.let { (obs.timestamp - it).coerceIn(0.0, 0.2) } ?: 0.0
        lastObservationTime = obs.timestamp
        if (!(phase is RecognitionPhase.Ready || phase is RecognitionPhase.Capture)) return
        val admissible = obs.leftShoulder != null && obs.rightShoulder != null && obs.handsVisible > 0
        if (!admissible && !flow.manualMode) return
        val windowSeconds = contracts.model.sequence.windowFrames / contracts.model.sequence.targetFps
        simulatedCaptureSeconds += dt
        captureProgress = minOf(1.0, simulatedCaptureSeconds / windowSeconds)
        if (captureProgress < 1) { apply(RecognitionEvent.CaptureProgress(captureProgress)); return }
        simulatedCaptureSeconds = 0.0
        apply(RecognitionEvent.WindowFull)
        if (inferenceInFlight) return
        inferenceInFlight = true
        scope.launch {
            try {
                val input = ModelInput(FloatArray(contracts.model.sequence.windowFrames * 226))
                val local = RecognitionPipeline(contracts.model, uncertainAfterPredictions = contracts.model.decision.voteWindow)
                var decision: RecognitionPipeline.Decision = RecognitionPipeline.Decision.Pending
                repeat(contracts.model.decision.voteWindow) {
                    if (decision != RecognitionPipeline.Decision.Pending) return@repeat
                    decision = local.handle(backend.engine.predict(input))
                }
                val dd = decision
                if (dd is RecognitionPipeline.Decision.Accepted) {
                    val l = label(dd.index)
                    lastResult = l to dd.probability
                    if (tokens.lastOrNull() != l) tokens = (tokens + l).takeLast(5)
                    apply(RecognitionEvent.Accepted(dd.index, dd.probability))
                } else apply(RecognitionEvent.NoConsensus)
                scheduleReturnToReady()
            } finally {
                inferenceInFlight = false
            }
        }
    }

    private fun scheduleReturnToReady() {
        resultJob?.cancel()
        resultJob = scope.launch {
            delay(1500)
            apply(RecognitionEvent.ResultShownLongEnough)
        }
    }

    // Estado y accesibilidad

    private fun apply(event: RecognitionEvent) {
        phase = flow.send(event)
        if (phase is RecognitionPhase.Framing) { simulatedCaptureSeconds = 0.0; captureProgress = 0.0 }
        updateMessage()
    }

    private fun updateMessage() {
        val target = practiceTarget?.displayName
        val text = target?.let { practiceText(practiceOutcome, it, phase) } ?: phaseText()
        if (text == message) return
        message = text
        val urgent = practiceOutcome != PracticeEvaluator.Verdict.Pending || phase is RecognitionPhase.Result || phase is RecognitionPhase.Uncertain
        onAnnounce?.invoke(text, urgent)
    }

    private fun phaseText(): String = when (val p = phase) {
        RecognitionPhase.Permission -> "Necesitamos permiso de cámara"
        RecognitionPhase.CameraWarmup -> "Preparando cámara…"
        RecognitionPhase.Paused -> "Cámara en pausa"
        is RecognitionPhase.Error -> failureText(p.failure)
        RecognitionPhase.Inference -> "Reconociendo…"
        RecognitionPhase.Uncertain -> "No pude reconocer la seña; intenta de nuevo"
        is RecognitionPhase.Result -> lastResult?.let { "Reconocí: ${it.first}" } ?: "Listo para signar"
        is RecognitionPhase.Capture -> "Signa ahora"
        RecognitionPhase.Ready -> if (flow.manualMode) "Modo manual: signa cuando quieras" else framingMachine.message
        RecognitionPhase.Framing -> framingMachine.message
    }

    companion object {
        fun failureText(f: RecognitionFailure): String = when (f) {
            RecognitionFailure.CameraDenied -> "Activa la cámara en Ajustes"
            RecognitionFailure.CameraUnavailable -> "No se pudo abrir la cámara"
            RecognitionFailure.CameraInterrupted -> "La cámara se interrumpió"
            is RecognitionFailure.Engine -> "El reconocimiento no está disponible"
        }

        fun practiceText(v: PracticeEvaluator.Verdict, target: String, phase: RecognitionPhase): String? = when (v) {
            is PracticeEvaluator.Verdict.Perfect -> "¡Muy bien! LISA reconoció «$target»"
            is PracticeEvaluator.Verdict.Close -> "¡Casi! «$target» quedó en el lugar ${v.rank}"
            is PracticeEvaluator.Verdict.TryAgain -> "Intenta de nuevo «$target»"
            PracticeEvaluator.Verdict.Pending -> when (phase) {
                RecognitionPhase.Ready, is RecognitionPhase.Capture, is RecognitionPhase.Result,
                RecognitionPhase.Uncertain, RecognitionPhase.Inference -> "Signa «$target»"
                else -> null
            }
        }
    }
}
