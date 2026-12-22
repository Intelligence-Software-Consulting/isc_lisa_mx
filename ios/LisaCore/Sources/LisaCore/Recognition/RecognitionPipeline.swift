import Foundation

/// Flujo continuo del contrato, sin cámara ni UI:
/// cuadro admisible → ventana de 30 (oldest_first) → ¿hay seña? → inferencia cada 2 cuadros →
/// racha estable de ≥0.45 s con p ≥ 0.9 → palabra aceptada. Al bajar las manos se cierra el
/// episodio: si no se aceptó nada, gana la palabra con más evidencia o «no pude reconocer».
public struct RecognitionPipeline: Sendable {
    public private(set) var window: SequenceWindow
    public private(set) var policy: DecisionPolicy
    /// Inferencias seguidas sin aceptar nada antes de avisar "No pude reconocer la seña".
    public let uncertainAfterPredictions: Int
    /// Regla «¿hay alguien signando?». `nil` la desactiva.
    public var activityGate: SigningActivityGate? = SigningActivityGate()
    /// Alto/ancho de la imagen actual (9/16 horizontal, 16/9 vertical), para la regla de actividad.
    public var imageAspect: Float = 9.0 / 16.0
    /// `true` mientras las ventanas no tienen manos en el espacio de signado (no se infiere).
    public private(set) var isIdle = false
    /// Reloj (s) del último cuadro de la última ventana enviada al motor.
    public private(set) var lastWindowTime: TimeInterval?
    private var predictionsWithoutAcceptance = 0
    private var uncertainReported = false

    public init(contract: ModelContract, uncertainAfterPredictions: Int = 45) {
        self.window = SequenceWindow(contract: contract)
        self.policy = DecisionPolicy(contract: contract)
        self.uncertainAfterPredictions = uncertainAfterPredictions
    }

    public enum FrameAction: Equatable, Sendable {
        case none
        /// Hay una ventana nueva lista para el motor.
        case infer(ModelInput)
        /// Se perdió la persona o las manos demasiado tiempo: se vació la ventana.
        /// Si el episodio dejó una decisión pendiente, viene aquí.
        case reset(Decision)
        /// Se bajaron las manos: se cerró el episodio con esta decisión (`.pending` si no había nada).
        case episodeEnded(Decision)
    }

    public enum Decision: Equatable, Sendable {
        case accepted(index: Int, probability: Float)
        case repeated(index: Int)
        case pending
        case uncertain
    }

    public var captureProgress: Double { window.fillFraction }

    public mutating func ingest(_ frame: KeypointFrame) -> FrameAction {
        switch window.push(frame) {
        case .readyForInference:
            guard let values = window.tensor(), let input = try? ModelInput(frames: window.capacity, values: values) else { return .none }
            if let gate = activityGate, !gate.isSigning(values: values, frames: window.capacity, imageAspect: imageAspect) {
                // Manos en reposo: no se infiere y se cierra el episodio (una sola decisión por seña).
                guard !isIdle else { return .none }
                isIdle = true
                let d = closeEpisode()
                return .episodeEnded(d)
            }
            isIdle = false
            lastWindowTime = frame.timestamp
            return .infer(input.with(imageAspect: imageAspect))
        case .reset:
            let d = closeEpisode()
            return .reset(d)
        case .accepted, .rejected:
            return .none
        }
    }

    public mutating func handle(_ output: ModelOutput) -> Decision {
        map(policy.ingest(output, at: lastWindowTime))
    }

    private mutating func closeEpisode() -> Decision {
        let d = map(policy.endEpisode(), countPending: false)
        resetDecision()
        return d
    }

    private mutating func map(_ outcome: DecisionPolicy.Outcome, countPending: Bool = true) -> Decision {
        switch outcome {
        case .uncertain:
            return .uncertain
        case .accepted(let i, let p):
            predictionsWithoutAcceptance = 0; uncertainReported = false
            return .accepted(index: i, probability: p)
        case .repeated(let i):
            predictionsWithoutAcceptance = 0
            return .repeated(index: i)
        case .pending:
            guard countPending else { return .pending }
            predictionsWithoutAcceptance += 1
            if predictionsWithoutAcceptance >= uncertainAfterPredictions, !uncertainReported {
                uncertainReported = true
                return .uncertain
            }
            return .pending
        }
    }

    /// Se llama cuando el encuadre deja de estar listo (contrato: reset_rules.framing_state_not_ready).
    public mutating func reset(keepTokens: Bool = true) {
        window.reset()
        isIdle = false
        lastWindowTime = nil
        policy.reset(keepTokens: keepTokens)
        resetDecision()
    }

    private mutating func resetDecision() {
        predictionsWithoutAcceptance = 0
        uncertainReported = false
    }
}
