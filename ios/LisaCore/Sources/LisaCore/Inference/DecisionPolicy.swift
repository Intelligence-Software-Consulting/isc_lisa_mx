import Foundation

/// Política de decisión del contrato §8 (la misma que `run_case_inference`):
/// acepta la clase c si p(c) > umbral del contrato (0.9), c es la moda de las últimas 10 predicciones
/// y c es también la predicción actual. No repite palabras consecutivas.
public struct DecisionPolicy: Sendable {
    public let acceptThreshold: Float
    public let voteWindow: Int
    public let dedupeConsecutive: Bool
    public let maxVisibleTokens: Int

    private var recent: [Int] = []
    public private(set) var tokens: [Int] = []

    public init(acceptThreshold: Float = 0.8, voteWindow: Int = 10, dedupeConsecutive: Bool = true, maxVisibleTokens: Int = 5) {
        self.acceptThreshold = acceptThreshold
        self.voteWindow = voteWindow
        self.dedupeConsecutive = dedupeConsecutive
        self.maxVisibleTokens = maxVisibleTokens
    }

    public init(contract: ModelContract) {
        self.init(acceptThreshold: Float(contract.decision.acceptThreshold),
                  voteWindow: contract.decision.voteWindow,
                  dedupeConsecutive: contract.decision.dedupeConsecutive,
                  maxVisibleTokens: contract.decision.maxVisibleTokens)
    }

    public enum Outcome: Equatable, Sendable {
        /// Nueva palabra aceptada.
        case accepted(index: Int, probability: Float)
        /// Aceptada, pero es la misma que la anterior: no se agrega.
        case repeated(index: Int)
        /// Aún no hay suficiente consenso.
        case pending
    }

    public mutating func ingest(_ output: ModelOutput) -> Outcome {
        guard let top = output.top else { return .pending }
        recent.append(top.index)
        if recent.count > voteWindow { recent.removeFirst(recent.count - voteWindow) }

        guard top.probability > acceptThreshold, mode(of: recent) == top.index else { return .pending }
        if dedupeConsecutive, tokens.last == top.index { return .repeated(index: top.index) }
        tokens.append(top.index)
        if tokens.count > maxVisibleTokens { tokens.removeFirst(tokens.count - maxVisibleTokens) }
        return .accepted(index: top.index, probability: top.probability)
    }

    public mutating func reset(keepTokens: Bool = true) {
        recent.removeAll()
        if !keepTokens { tokens.removeAll() }
    }

    /// Moda; en empate gana la clase vista más recientemente (determinista).
    private func mode(of xs: [Int]) -> Int? {
        var counts: [Int: Int] = [:]
        for x in xs { counts[x, default: 0] += 1 }
        let best = counts.values.max() ?? 0
        return xs.reversed().first { counts[$0] == best }
    }
}
