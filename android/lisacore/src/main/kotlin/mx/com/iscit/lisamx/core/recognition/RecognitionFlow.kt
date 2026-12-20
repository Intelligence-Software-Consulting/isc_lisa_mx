package mx.com.iscit.lisamx.core.recognition

/** Fases del flujo de reconocimiento (réplica de `RecognitionFlow.swift`). */
sealed interface RecognitionPhase {
    data object Permission : RecognitionPhase
    data object CameraWarmup : RecognitionPhase
    data object Framing : RecognitionPhase
    data object Ready : RecognitionPhase
    data class Capture(val progress: Double) : RecognitionPhase
    data object Inference : RecognitionPhase
    data class Result(val labelIndex: Int, val probability: Float) : RecognitionPhase
    data object Uncertain : RecognitionPhase
    data object Paused : RecognitionPhase
    data class Error(val failure: RecognitionFailure) : RecognitionPhase

    val acceptsFrames: Boolean
        get() = this is Framing || this is Ready || this is Capture || this is Inference || this is Result || this is Uncertain
}

sealed interface RecognitionFailure {
    data object CameraDenied : RecognitionFailure
    data object CameraUnavailable : RecognitionFailure
    data object CameraInterrupted : RecognitionFailure
    data class Engine(val message: String) : RecognitionFailure
}

sealed interface RecognitionEvent {
    data object PermissionGranted : RecognitionEvent
    data object PermissionDenied : RecognitionEvent
    data object CameraStarted : RecognitionEvent
    data class CameraFailed(val failure: RecognitionFailure) : RecognitionEvent
    data class FramingChanged(val isReady: Boolean) : RecognitionEvent
    data class CaptureProgress(val progress: Double) : RecognitionEvent
    data object WindowFull : RecognitionEvent
    data class Accepted(val labelIndex: Int, val probability: Float) : RecognitionEvent
    data object NoConsensus : RecognitionEvent
    data object ResultShownLongEnough : RecognitionEvent
    data object Pause : RecognitionEvent
    data object Resume : RecognitionEvent
    data class EngineFailed(val message: String) : RecognitionEvent
}

/** Máquina de estados pura (sin tiempo ni cámara) para poder probarla. */
class RecognitionFlow(var manualMode: Boolean = false) {
    var phase: RecognitionPhase = RecognitionPhase.Permission
        private set

    fun send(event: RecognitionEvent): RecognitionPhase {
        phase = reduce(phase, event, manualMode)
        return phase
    }

    companion object {
        fun reduce(p: RecognitionPhase, e: RecognitionEvent, manualMode: Boolean): RecognitionPhase {
            val afterCamera = if (manualMode) RecognitionPhase.Ready else RecognitionPhase.Framing
            if (e is RecognitionEvent.Pause) {
                return if (p is RecognitionPhase.Paused || p is RecognitionPhase.Error || p is RecognitionPhase.Permission) p
                else RecognitionPhase.Paused
            }
            if (p is RecognitionPhase.Paused) return if (e is RecognitionEvent.Resume) afterCamera else p
            if (e is RecognitionEvent.PermissionDenied) return RecognitionPhase.Error(RecognitionFailure.CameraDenied)
            if (p is RecognitionPhase.Permission && e is RecognitionEvent.PermissionGranted) return RecognitionPhase.CameraWarmup
            if (p is RecognitionPhase.CameraWarmup && e is RecognitionEvent.CameraStarted) return afterCamera
            if (e is RecognitionEvent.CameraFailed) return RecognitionPhase.Error(e.failure)
            if (p is RecognitionPhase.Error) {
                if (e is RecognitionEvent.PermissionGranted && p.failure == RecognitionFailure.CameraDenied) return RecognitionPhase.CameraWarmup
                if (e is RecognitionEvent.CameraStarted) return afterCamera
                return p
            }
            if (e is RecognitionEvent.EngineFailed) return RecognitionPhase.Error(RecognitionFailure.Engine(e.message))

            val live = p is RecognitionPhase.Ready || p is RecognitionPhase.Capture
            return when {
                p is RecognitionPhase.Framing && e == RecognitionEvent.FramingChanged(true) -> RecognitionPhase.Ready
                live && e == RecognitionEvent.FramingChanged(false) && !manualMode -> RecognitionPhase.Framing
                live && e is RecognitionEvent.CaptureProgress -> RecognitionPhase.Capture(e.progress)
                live && e is RecognitionEvent.WindowFull -> RecognitionPhase.Inference
                e is RecognitionEvent.Accepted && (live || p is RecognitionPhase.Inference || p is RecognitionPhase.Result || p is RecognitionPhase.Uncertain) ->
                    RecognitionPhase.Result(e.labelIndex, e.probability)
                e is RecognitionEvent.NoConsensus && (live || p is RecognitionPhase.Inference) -> RecognitionPhase.Uncertain
                (p is RecognitionPhase.Result || p is RecognitionPhase.Uncertain) && e is RecognitionEvent.ResultShownLongEnough -> RecognitionPhase.Ready
                (p is RecognitionPhase.Result || p is RecognitionPhase.Uncertain) && e == RecognitionEvent.FramingChanged(false) && !manualMode -> RecognitionPhase.Framing
                else -> p
            }
        }
    }
}
