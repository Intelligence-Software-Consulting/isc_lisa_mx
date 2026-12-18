import Foundation

/// Motor SIMULADO. No mira los puntos: devuelve distribuciones programadas para poder
/// probar la interfaz, la máquina de estados y la política de decisión sin el modelo real.
/// La UI debe marcar sus resultados como "Simulación".
public actor SimulatedInferenceEngine: InferenceEngine {
    public nonisolated let descriptor: EngineDescriptor

    /// Guion de clases a "reconocer". `nil` produce una salida incierta (distribución plana).
    private let script: [Int?]
    private var cursor = 0
    private var callsOnCurrent = 0
    private let callsPerScriptItem: Int
    private let simulatedLatency: TimeInterval

    public init(classCount: Int = 150,
                script: [Int?] = [7, 1, nil, 20],
                callsPerScriptItem: Int = 10,
                simulatedLatency: TimeInterval = 0.012) {
        self.descriptor = EngineDescriptor(kind: .simulated, modelId: "simulado", classCount: classCount)
        self.script = script.isEmpty ? [nil] : script
        self.callsPerScriptItem = max(1, callsPerScriptItem)
        self.simulatedLatency = simulatedLatency
    }

    public func warmUp() async throws {}

    public func predict(_ input: ModelInput) async throws -> ModelOutput {
        try Task.checkCancellation()
        let n = descriptor.classCount
        let target = script[cursor % script.count]
        callsOnCurrent += 1
        if callsOnCurrent >= callsPerScriptItem { callsOnCurrent = 0; cursor += 1 }

        var probs = [Float](repeating: 0, count: n)
        if let target, target < n {
            let peak: Float = 0.92
            let rest = (1 - peak) / Float(n - 1)
            for i in 0..<n { probs[i] = i == target ? peak : rest }
        } else {
            for i in 0..<n { probs[i] = 1 / Float(n) }
        }
        return ModelOutput(probabilities: probs, latency: simulatedLatency)
    }
}
