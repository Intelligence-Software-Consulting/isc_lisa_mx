import Foundation

/// Flujo continuo del contrato, sin cámara ni UI:
/// cuadro admisible → ventana de 30 (oldest_first) → inferencia cada 2 cuadros →
/// votación de 10 con p > umbral (0.9) → palabra aceptada, o "no pude reconocer" si no hay consenso.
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
    private var predictionsWithoutAcceptance = 0
    private var uncertainReported = false

    public init(contract: ModelContract, uncertainAfterPredictions: Int = 20) {
        self.window = SequenceWindow(contract: contract)
        self.policy = DecisionPolicy(contract: contract)
        self.uncertainAfterPredictions = uncertainAfterPredictions
    }

    public enum FrameAction: Equatable, Sendable {
        case none
        /// Hay una ventana nueva lista para el motor.
        case infer(ModelInput)
        /// Se perdió la persona o las manos demasiado tiempo: se vació la ventana.
        case reset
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
                // Manos en reposo: no se infiere y se olvidan los votos para no arrastrar palabras viejas.
                if !isIdle { isIdle = true; policy.reset(keepTokens: true); resetDecision() }
                return .none
            }
            isIdle = false
            return .infer(input.with(imageAspect: imageAspect))
        case .reset:
            resetDecision()
            return .reset
        case .accepted, .rejected:
            return .none
        }
    }

    public mutating func handle(_ output: ModelOutput) -> Decision {
        switch policy.ingest(output) {
        case .accepted(let i, let p):
            predictionsWithoutAcceptance = 0; uncertainReported = false
            return .accepted(index: i, probability: p)
        case .repeated(let i):
            predictionsWithoutAcceptance = 0
            return .repeated(index: i)
        case .pending:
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
        policy.reset(keepTokens: keepTokens)
        resetDecision()
    }

    private mutating func resetDecision() {
        predictionsWithoutAcceptance = 0
        uncertainReported = false
    }
}
