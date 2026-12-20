package mx.com.iscit.lisamx.core.recognition

import mx.com.iscit.lisamx.core.contract.ModelContract
import mx.com.iscit.lisamx.core.inference.DecisionPolicy
import mx.com.iscit.lisamx.core.inference.KeypointFrame
import mx.com.iscit.lisamx.core.inference.ModelInput
import mx.com.iscit.lisamx.core.inference.ModelOutput
import mx.com.iscit.lisamx.core.inference.SequenceWindow

/**
 * Flujo continuo del contrato, sin cámara ni UI: cuadro admisible → ventana de 30 → inferencia cada
 * 2 cuadros → votación de 10 con p > 0.9 → palabra aceptada, o "no pude reconocer" sin consenso.
 */
class RecognitionPipeline(contract: ModelContract, val uncertainAfterPredictions: Int = 20) {
    val window = SequenceWindow(contract)
    val policy = DecisionPolicy(contract)
    /** Regla «¿hay alguien signando?». `null` la desactiva. */
    var activityGate: SigningActivityGate? = SigningActivityGate()
    /** Alto/ancho de la imagen actual (9/16 horizontal, 16/9 vertical). */
    var imageAspect: Float = 9f / 16f
    /** `true` mientras las ventanas no tienen manos en el espacio de signado. */
    var isIdle = false
        private set
    private var predictionsWithoutAcceptance = 0
    private var uncertainReported = false

    sealed interface FrameAction {
        data object None : FrameAction
        class Infer(val input: ModelInput) : FrameAction
        data object Reset : FrameAction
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
                    // Manos en reposo: no se infiere y se olvidan los votos.
                    if (!isIdle) { isIdle = true; policy.reset(keepTokens = true); resetDecision() }
                    FrameAction.None
                } else {
                    isIdle = false
                    FrameAction.Infer(ModelInput(values, frames = window.capacity, imageAspect = imageAspect))
                }
            }
        }
        SequenceWindow.PushResult.RESET -> { resetDecision(); FrameAction.Reset }
        else -> FrameAction.None
    }

    fun handle(output: ModelOutput): Decision = when (val o = policy.ingest(output)) {
        is DecisionPolicy.Outcome.Accepted -> {
            predictionsWithoutAcceptance = 0; uncertainReported = false
            Decision.Accepted(o.index, o.probability)
        }
        is DecisionPolicy.Outcome.Repeated -> { predictionsWithoutAcceptance = 0; Decision.Repeated(o.index) }
        DecisionPolicy.Outcome.Pending -> {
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
        policy.reset(keepTokens)
        resetDecision()
    }

    private fun resetDecision() { predictionsWithoutAcceptance = 0; uncertainReported = false }
}
