import Foundation

/// Máquina de estados del flujo de reconocimiento que pide el prompt maestro:
/// permission → cameraWarmup → framing → ready → capture → inference → result/uncertain → ready.
/// `paused` y `error` son estados aparte. Es pura (sin tiempo ni cámara) para poder probarla.
public enum RecognitionPhase: Equatable, Sendable {
    case permission
    case cameraWarmup
    case framing
    case ready
    /// Llenando la ventana de 30 cuadros; `progress` ∈ [0,1].
    case capture(progress: Double)
    case inference
    case result(labelIndex: Int, probability: Float)
    case uncertain
    case paused(resumeTo: Resumable)
    case error(RecognitionFailure)

    public enum Resumable: Equatable, Sendable { case framing }

    public var acceptsFrames: Bool {
        switch self {
        case .framing, .ready, .capture, .inference, .result, .uncertain: return true
        default: return false
        }
    }
}

public enum RecognitionFailure: Equatable, Sendable {
    case cameraDenied
    case cameraUnavailable
    case cameraInterrupted
    case engine(String)
}

public enum RecognitionEvent: Equatable, Sendable {
    case permissionGranted
    case permissionDenied
    case cameraStarted
    case cameraFailed(RecognitionFailure)
    case framingChanged(isReady: Bool)
    case captureProgress(Double)
    case windowFull
    case accepted(labelIndex: Int, probability: Float)
    case noConsensus
    case resultShownLongEnough
    case pause
    case resume
    case engineFailed(String)
}

public struct RecognitionFlow: Sendable {
    public private(set) var phase: RecognitionPhase = .permission
    /// Modo manual: sin guía de encuadre, se considera listo en cuanto hay cámara.
    public var manualMode: Bool

    public init(manualMode: Bool = false) { self.manualMode = manualMode }

    @discardableResult
    public mutating func send(_ event: RecognitionEvent) -> RecognitionPhase {
        phase = Self.reduce(phase, event, manualMode: manualMode)
        return phase
    }

    static func reduce(_ p: RecognitionPhase, _ e: RecognitionEvent, manualMode: Bool) -> RecognitionPhase {
        switch (p, e) {
        case (_, .pause):
            if case .paused = p { return p }
            if case .error = p { return p }
            if case .permission = p { return p }
            return .paused(resumeTo: .framing)
        case (.paused, .resume):
            return manualMode ? .ready : .framing
        case (.paused, _):
            return p

        case (_, .permissionDenied):
            return .error(.cameraDenied)
        case (.permission, .permissionGranted):
            return .cameraWarmup
        case (.cameraWarmup, .cameraStarted):
            return manualMode ? .ready : .framing
        case (_, .cameraFailed(let f)):
            return .error(f)
        case (.error(let f), .permissionGranted) where f == .cameraDenied:
            return .cameraWarmup
        case (.error, .cameraStarted):
            return manualMode ? .ready : .framing
        case (.error, _):
            return p

        case (_, .engineFailed(let m)):
            return .error(.engine(m))

        // Encuadre
        case (.framing, .framingChanged(true)):
            return .ready
        case (.ready, .framingChanged(false)) where !manualMode,
             (.capture, .framingChanged(false)) where !manualMode:
            return .framing
        case (.ready, .captureProgress(let x)):
            return .capture(progress: x)
        case (.capture, .captureProgress(let x)):
            return .capture(progress: x)
        case (.ready, .windowFull), (.capture, .windowFull):
            return .inference

        // Decisión. En el flujo continuo del contrato la decisión puede llegar en cualquier
        // momento con cámara activa (no solo tras .inference).
        case (.inference, .accepted(let i, let pr)), (.ready, .accepted(let i, let pr)),
             (.capture, .accepted(let i, let pr)), (.result, .accepted(let i, let pr)),
             (.uncertain, .accepted(let i, let pr)):
            return .result(labelIndex: i, probability: pr)
        case (.inference, .noConsensus), (.ready, .noConsensus), (.capture, .noConsensus):
            return .uncertain
        case (.result, .resultShownLongEnough), (.uncertain, .resultShownLongEnough):
            return .ready
        case (.result, .framingChanged(false)) where !manualMode,
             (.uncertain, .framingChanged(false)) where !manualMode:
            return .framing

        default:
            return p
        }
    }
}
