package mx.com.iscit.lisamx.core.framing

/** Estado visible de la guía de encuadre. */
sealed interface FramingState {
    /** Hay al menos un problema; `issue` es el que se muestra. */
    data class Searching(val issue: FramingIssue) : FramingState
    /** Sin problemas, esperando a cumplir el tiempo estable. `progress` ∈ [0,1]. */
    data class Stabilizing(val progress: Double) : FramingState
    /** Encuadre estable: "Listo para signar". */
    data object Ready : FramingState

    val isReady: Boolean get() = this == Ready
}

/**
 * Convierte evaluaciones cuadro a cuadro en un estado estable y sin parpadeo:
 * - "Listo" solo tras `stable_seconds_to_ready` sin problemas.
 * - Desde "Listo", solo sale tras `leave_ready_after_seconds` seguidos con problemas (histéresis).
 * - El mensaje cambia solo si el nuevo problema persiste `message_min_hold_seconds`.
 */
class FramingStateMachine(val guidance: FramingGuidance) {
    var state: FramingState = FramingState.Searching(FramingIssue.NO_PERSON)
        private set
    var stableSecondsToReady: Double = guidance.timing.stableSecondsToReady
    /** Define a quién van dirigidos los mensajes. */
    var camera: CameraPosition = CameraPosition.BACK

    private val evaluator = FramingEvaluator(guidance)
    private var cleanSince: Double? = null
    private var troubledSince: Double? = null
    private var candidateIssue: FramingIssue? = null
    private var candidateSince: Double? = null

    fun reset() {
        state = FramingState.Searching(FramingIssue.NO_PERSON)
        evaluator.reset()
        cleanSince = null; troubledSince = null; candidateIssue = null; candidateSince = null
    }

    fun update(o: BodyObservation): FramingState {
        val issues = evaluator.evaluate(o)
        val t = o.timestamp
        val top = issues.firstOrNull()
        if (top != null) {
            cleanSince = null
            if (troubledSince == null) troubledSince = t
            if (state.isReady && t - (troubledSince ?: t) < guidance.timing.leaveReadyAfterSeconds &&
                top != FramingIssue.ROTATE_DEVICE && top != FramingIssue.NO_PERSON
            ) return state // histéresis
            state = FramingState.Searching(debounced(top, t))
            return state
        }
        troubledSince = null
        candidateIssue = null; candidateSince = null
        if (state.isReady) return state
        if (cleanSince == null) cleanSince = t
        val elapsed = t - (cleanSince ?: t)
        state = if (elapsed >= stableSecondsToReady) FramingState.Ready
        else FramingState.Stabilizing((elapsed / maxOf(stableSecondsToReady, 0.001)).coerceIn(0.0, 1.0))
        return state
    }

    private fun debounced(issue: FramingIssue, t: Double): FramingIssue {
        val shown = (state as? FramingState.Searching)?.issue ?: run {
            candidateIssue = null; candidateSince = null
            return issue
        }
        if (issue == shown) { candidateIssue = null; candidateSince = null; return shown }
        if (issue == FramingIssue.ROTATE_DEVICE || issue == FramingIssue.NO_PERSON || shown == FramingIssue.NO_PERSON) return issue
        if (candidateIssue != issue) { candidateIssue = issue; candidateSince = t }
        if (t - (candidateSince ?: t) >= guidance.timing.messageMinHoldSeconds) {
            candidateIssue = null; candidateSince = null
            return issue
        }
        return shown
    }

    /** Texto de una línea para el estado actual. */
    val message: String
        get() = when (val s = state) {
            is FramingState.Searching -> guidance.message(s.issue, camera)
            is FramingState.Stabilizing -> guidance.states.stabilizing.messageEs ?: ""
            FramingState.Ready -> guidance.states.ready.messageEs ?: "Listo para signar"
        }
}
