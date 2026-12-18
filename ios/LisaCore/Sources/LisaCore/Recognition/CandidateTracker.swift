import Foundation

/// Las palabras más probables de los últimos instantes, para mostrar «candidatas» en pantalla.
/// Promedia las probabilidades de las últimas `window` inferencias (≈0.7 s a 30 FPS con paso 2)
/// para que la lista no parpadee en cada ventana.
public struct CandidateTracker: Sendable {
    public struct Candidate: Equatable, Sendable {
        public let index: Int
        public let probability: Float
        /// Lugar en la lista, desde 1.
        public let rank: Int
    }

    public let window: Int
    private var recent: [[Float]] = []

    public init(window: Int = 10) { self.window = max(1, window) }

    public var count: Int { recent.count }

    public mutating func ingest(_ output: ModelOutput) {
        guard !output.probabilities.isEmpty else { return }
        if let first = recent.first, first.count != output.probabilities.count { recent.removeAll() }
        recent.append(output.probabilities)
        if recent.count > window { recent.removeFirst(recent.count - window) }
    }

    public mutating func reset() { recent.removeAll() }

    /// Probabilidades promediadas (vacío si aún no hay inferencias).
    public var averaged: [Float] {
        guard let n = recent.first?.count else { return [] }
        var acc = [Float](repeating: 0, count: n)
        for p in recent { for i in 0..<n { acc[i] += p[i] } }
        let k = Float(recent.count)
        return acc.map { $0 / k }
    }

    /// Las `k` clases más probables, de mayor a menor.
    public func top(_ k: Int = 3) -> [Candidate] {
        let avg = averaged
        return avg.enumerated()
            .sorted { $0.element != $1.element ? $0.element > $1.element : $0.offset < $1.offset }
            .prefix(k)
            .enumerated()
            .map { Candidate(index: $0.element.offset, probability: $0.element.element, rank: $0.offset + 1) }
    }

    /// Lugar (desde 1) y probabilidad promediada de una clase.
    public func rank(of index: Int) -> (rank: Int, probability: Float)? {
        let avg = averaged
        guard avg.indices.contains(index) else { return nil }
        let p = avg[index]
        let better = avg.enumerated().filter { $0.element > p || ($0.element == p && $0.offset < index) }.count
        return (better + 1, p)
    }
}

/// Modo «Practica una seña»: la persona elige una palabra y la signa. En vez de adivinar entre 150,
/// solo se verifica esa palabra, que es mucho más fácil para el modelo actual (un solo señante de
/// entrenamiento) y convierte cada intento en un clip etiquetado.
public struct PracticeEvaluator: Sendable {
    public enum Verdict: Equatable, Sendable {
        /// Aún no hay suficiente evidencia.
        case pending
        /// La palabra quedó en primer lugar.
        case perfect(probability: Float)
        /// Quedó entre las primeras `acceptRank`.
        case close(rank: Int, probability: Float)
        /// Se acabó el tiempo del intento sin reconocerla; `bestRank` es el mejor lugar que alcanzó.
        case tryAgain(bestRank: Int?)
    }

    public let target: Int
    public let acceptRank: Int
    public let minCloseProbability: Float
    public let minPredictions: Int
    public let maxPredictions: Int

    private var tracker: CandidateTracker
    private var predictions = 0
    private var bestRank: Int?
    private var bestProbability: Float = 0
    private var finished = false

    /// - Parameters:
    ///   - acceptRank: lugar máximo que cuenta como «casi» (3 = entre las 3 primeras).
    ///   - minCloseProbability: probabilidad promediada mínima para «casi».
    ///   - minPredictions: inferencias antes de juzgar (evita aciertos por un solo instante).
    ///   - maxPredictions: duración del intento (≈60 inferencias ≈ 4 s a 30 FPS con paso 2).
    public init(target: Int, acceptRank: Int = 3, minCloseProbability: Float = 0.15,
                minPredictions: Int = 4, maxPredictions: Int = 60, averageWindow: Int = 6) {
        self.target = target
        self.acceptRank = acceptRank
        self.minCloseProbability = minCloseProbability
        self.minPredictions = minPredictions
        self.maxPredictions = maxPredictions
        self.tracker = CandidateTracker(window: averageWindow)
    }

    public var progress: Double { min(1, Double(predictions) / Double(maxPredictions)) }

    public mutating func ingest(_ output: ModelOutput) -> Verdict {
        guard !finished else { return .pending }
        tracker.ingest(output)
        predictions += 1
        guard predictions >= minPredictions, let r = tracker.rank(of: target) else { return .pending }
        if bestRank == nil || r.rank < bestRank! || (r.rank == bestRank! && r.probability > bestProbability) {
            bestRank = r.rank; bestProbability = r.probability
        }
        if r.rank == 1 { finished = true; return .perfect(probability: r.probability) }
        // «Casi» solo al final del intento, por si todavía llega al primer lugar.
        if predictions >= maxPredictions {
            finished = true
            if let b = bestRank, b <= acceptRank, bestProbability >= minCloseProbability {
                return .close(rank: b, probability: bestProbability)
            }
            return .tryAgain(bestRank: bestRank)
        }
        return .pending
    }

    /// Nuevo intento con la misma palabra.
    public mutating func reset() {
        tracker.reset(); predictions = 0; bestRank = nil; bestProbability = 0; finished = false
    }
}
