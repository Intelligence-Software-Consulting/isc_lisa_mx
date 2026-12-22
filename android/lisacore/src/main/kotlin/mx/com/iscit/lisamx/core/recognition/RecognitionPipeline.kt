package mx.com.iscit.lisamx.core.recognition

import mx.com.iscit.lisamx.core.contract.ModelContract
import mx.com.iscit.lisamx.core.inference.DecisionPolicy
import mx.com.iscit.lisamx.core.inference.KeypointFrame
import mx.com.iscit.lisamx.core.inference.ModelInput
import mx.com.iscit.lisamx.core.inference.ModelOutput
import mx.com.iscit.lisamx.core.inference.SequenceWindow

/**
 * Flujo continuo del contrato, sin cámara ni UI: cuadro admisible → ventana de 30 → ¿hay seña? →
 * inferencia cada 2 cuadros → racha estable ≥0.45 s con p ≥ 0.9 → palabra aceptada. Al bajar las manos
 * se cierra el episodio (una decisión por seña). Port de iOS `RecognitionPipeline` (22-dic-2026).
 */
class RecognitionPipeline(contract: ModelContract, val uncertainAfterPredictions: Int = 45) {
    val window = SequenceWindow(contract)
    val policy = DecisionPolicy(contract)
    /** Regla «¿hay alguien signando?». `null` la desactiva. */
    var activityGate: SigningActivityGate? = SigningActivityGate()
    /** Alto/ancho de la imagen actual (9/16 horizontal, 16/9 vertical). */
    var imageAspect: Float = 9f / 16f
    /** `true` mientras las ventanas no tienen manos en el espacio de signado. */
    var isIdle = false
        private set
    /** Reloj (s) del último cuadro de la última ventana enviada al motor. */
    var lastWindowTime: Double? = null
        private set
    private var predictionsWithoutAcceptance = 0
    private var uncertainReported = false

    sealed interface FrameAction {
        data object None : FrameAction
        class Infer(val input: ModelInput) : FrameAction
        /** Se perdió la persona o las manos: se vació la ventana (con la decisión pendiente del episodio). */
        data class Reset(val decision: Decision) : FrameAction
        /** Se bajaron las manos: se cerró el episodio con esta decisión ([Decision.Pending] si no había nada). */
        data class EpisodeEnded(val decision: Decision) : FrameAction
    }

    sealed interface Decision {
        data class Accepted(val index: Int, val probability: Float) : Decision
        data class Repeated(val index: Int) : Decision
        data object Pending : Decision
        data object Uncertain : Decision
    }

    val captureProgress: Double get() = window.fillFraction

    fun ingest(frame: KeypointFrame): FrameAction = when (window.push(frame)) {
        SequenceWindow.PushResult.READY_FOR_INFERENCE -> {
            val values = window.tensor()
            if (values == null) FrameAction.None
            else {
                val gate = activityGate
                if (gate != null && !gate.isSigning(values, window.capacity, imageAspect)) {
                    // Manos en reposo: no se infiere y se cierra el episodio (una sola decisión por seña).
                    if (isIdle) FrameAction.None
                    else { isIdle = true; FrameAction.EpisodeEnded(closeEpisode()) }
                } else {
                    isIdle = false
                    lastWindowTime = frame.timestamp
                    FrameAction.Infer(ModelInput(values, frames = window.capacity, imageAspect = imageAspect))
                }
            }
        }
        SequenceWindow.PushResult.RESET -> FrameAction.Reset(closeEpisode())
        else -> FrameAction.None
    }

    fun handle(output: ModelOutput): Decision = map(policy.ingest(output, lastWindowTime))

    private fun closeEpisode(): Decision {
        val d = map(policy.endEpisode(), countPending = false)
        resetDecision()
        return d
    }

    private fun map(o: DecisionPolicy.Outcome, countPending: Boolean = true): Decision = when (o) {
        DecisionPolicy.Outcome.Uncertain -> Decision.Uncertain
        is DecisionPolicy.Outcome.Accepted -> {
            predictionsWithoutAcceptance = 0; uncertainReported = false
            Decision.Accepted(o.index, o.probability)
        }
        is DecisionPolicy.Outcome.Repeated -> { predictionsWithoutAcceptance = 0; Decision.Repeated(o.index) }
        DecisionPolicy.Outcome.Pending -> if (!countPending) Decision.Pending else {
            predictionsWithoutAcceptance += 1
            if (predictionsWithoutAcceptance >= uncertainAfterPredictions && !uncertainReported) {
                uncertainReported = true
                Decision.Uncertain
            } else Decision.Pending
        }
    }

    /** Se llama cuando el encuadre deja de estar listo. */
    fun reset(keepTokens: Boolean = true) {
        window.reset()
        isIdle = false
        lastWindowTime = null
        policy.reset(keepTokens)
        resetDecision()
    }

    private fun resetDecision() { predictionsWithoutAcceptance = 0; uncertainReported = false }
}
