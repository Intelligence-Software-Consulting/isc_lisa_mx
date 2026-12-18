import Foundation

/// Estado visible de la guía de encuadre.
public enum FramingState: Equatable, Sendable {
    /// Hay al menos un problema; `issue` es el que se muestra.
    case searching(issue: FramingIssue)
    /// Sin problemas, esperando a cumplir el tiempo estable. `progress` ∈ [0,1].
    case stabilizing(progress: Double)
    /// Encuadre estable: "Listo para signar". No implica que la seña sea válida.
    case ready

    public var isReady: Bool { self == .ready }
}

/// Convierte evaluaciones cuadro a cuadro en un estado estable y sin parpadeo:
/// - "Listo para signar" solo tras `stable_seconds_to_ready` (0.7 s) sin problemas.
/// - Desde "Listo", solo sale tras `leave_ready_after_seconds` seguidos con problemas (histéresis),
///   para tolerar que las manos salgan un instante del cuadro.
/// - El mensaje mostrado cambia solo si el nuevo problema persiste `message_min_hold_seconds`.
public struct FramingStateMachine: Sendable {
    public private(set) var state: FramingState = .searching(issue: .noPerson)
    public let guidance: FramingGuidance
    public var stableSecondsToReady: Double
    /// Define a quién van dirigidos los mensajes.
    public var camera: CameraPosition = .back

    private var evaluator: FramingEvaluator
    private var cleanSince: TimeInterval?
    private var troubledSince: TimeInterval?
    private var candidateIssue: FramingIssue?
    private var candidateSince: TimeInterval?

    public init(guidance: FramingGuidance) {
        self.guidance = guidance
        self.evaluator = FramingEvaluator(guidance: guidance)
        self.stableSecondsToReady = guidance.timing.stableSecondsToReady
    }

    public mutating func reset() {
        state = .searching(issue: .noPerson)
        evaluator.reset()
        cleanSince = nil; troubledSince = nil; candidateIssue = nil; candidateSince = nil
    }

    /// Procesa un cuadro y devuelve el nuevo estado.
    @discardableResult
    public mutating func update(_ o: BodyObservation) -> FramingState {
        let issues = evaluator.evaluate(o)
        let t = o.timestamp

        if let top = issues.first {
            cleanSince = nil
            if troubledSince == nil { troubledSince = t }

            if state.isReady, t - (troubledSince ?? t) < guidance.timing.leaveReadyAfterSeconds,
               top != .rotateDevice, top != .noPerson {
                return state // histéresis: seguimos listos un momento
            }
            state = .searching(issue: debounced(top, at: t))
            return state
        }

        troubledSince = nil
        candidateIssue = nil; candidateSince = nil
        if state.isReady { return state }
        if cleanSince == nil { cleanSince = t }
        let elapsed = t - (cleanSince ?? t)
        if elapsed >= stableSecondsToReady {
            state = .ready
        } else {
            state = .stabilizing(progress: min(1, max(0, elapsed / max(stableSecondsToReady, 0.001))))
        }
        return state
    }

    /// Mantiene el mensaje anterior hasta que el nuevo persista lo suficiente.
    private mutating func debounced(_ issue: FramingIssue, at t: TimeInterval) -> FramingIssue {
        guard case .searching(let shown) = state else {
            candidateIssue = nil; candidateSince = nil
            return issue
        }
        if issue == shown { candidateIssue = nil; candidateSince = nil; return shown }
        // Los problemas bloqueantes se muestran de inmediato.
        if issue == .rotateDevice || issue == .noPerson || shown == .noPerson { return issue }
        if candidateIssue != issue { candidateIssue = issue; candidateSince = t }
        if t - (candidateSince ?? t) >= guidance.timing.messageMinHoldSeconds {
            candidateIssue = nil; candidateSince = nil
            return issue
        }
        return shown
    }

    /// Texto de una línea para el estado actual.
    public var message: String {
        switch state {
        case .searching(let issue): return guidance.message(for: issue, camera: camera)
        case .stabilizing: return guidance.states.stabilizing.messageEs ?? ""
        case .ready: return guidance.states.ready.messageEs ?? "Listo para signar"
        }
    }
}
