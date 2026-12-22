import Foundation

/// Política de decisión (contrato §8), versión «racha estable» del 22-dic-2026.
///
/// Problema que resuelve: con la ventana deslizante, las ventanas de transición (al subir o bajar las
/// manos) contienen media seña y el modelo las clasifica con mucha seguridad como OTRA palabra
/// (p. ej. «perro» 99 % justo antes de «inyección»). La regla anterior (moda de 10 + p > 0.9) aceptaba
/// esas palabras porque al inicio bastaban 1-3 votos para ser la moda.
///
/// Regla nueva:
/// 1. **Racha estable:** se acepta la clase c cuando es la primera, con p ≥ `acceptThreshold`, en
///    ventanas CONSECUTIVAS durante al menos `minRunSeconds` (0.45 s). En la simulación con señas
///    reales, la parte central de una seña dura 0.5-1.3 s y las transiciones como mucho 0.35 s.
/// 2. **Cierre del episodio:** si al bajar las manos no se aceptó nada, gana la clase con más
///    evidencia segura (suma de p en las ventanas donde fue primera con p ≥ umbral), solo si tiene al
///    menos `minEpisodeVotes` ventanas y supera a la segunda por `episodeMargin`. Si no, «no pude reconocer».
/// 3. No repite palabras consecutivas y guarda como mucho `maxVisibleTokens`.
public struct DecisionPolicy: Sendable {
    public let acceptThreshold: Float
    public let minRunSeconds: Double
    public let minEpisodeVotes: Int
    public let episodeMargin: Float
    public let dedupeConsecutive: Bool
    public let maxVisibleTokens: Int
    /// Tiempo entre ventanas cuando no se conoce el reloj (2 cuadros a 30 FPS).
    public static let nominalWindowInterval: Double = 2.0 / 30.0

    public private(set) var tokens: [Int] = []

    // Racha actual
    private var runClass: Int?
    private var runStart: TimeInterval = 0
    private var runAccepted = false
    // Episodio actual (desde que se levantan las manos hasta que se bajan)
    private var episodeScore: [Int: Float] = [:]
    private var episodeVotes: [Int: Int] = [:]
    private var episodeAccepted = false
    private var episodeInferences = 0
    /// Ventanas mínimas de un episodio para avisar «no pude reconocer» al cerrarlo (≈0.5 s).
    public static let minEpisodeInferencesForUncertain = 8
    private var syntheticClock: TimeInterval = 0

    public init(acceptThreshold: Float = 0.9, minRunSeconds: Double = 0.45, minEpisodeVotes: Int = 3,
                episodeMargin: Float = 1.5, dedupeConsecutive: Bool = true, maxVisibleTokens: Int = 5) {
        self.acceptThreshold = acceptThreshold
        self.minRunSeconds = minRunSeconds
        self.minEpisodeVotes = minEpisodeVotes
        self.episodeMargin = episodeMargin
        self.dedupeConsecutive = dedupeConsecutive
        self.maxVisibleTokens = maxVisibleTokens
    }

    public init(contract: ModelContract) {
        let d = contract.decision
        self.init(acceptThreshold: Float(d.acceptThreshold),
                  minRunSeconds: d.minRunSeconds ?? 0.45,
                  minEpisodeVotes: d.minEpisodeVotes ?? 3,
                  episodeMargin: Float(d.episodeMargin ?? 1.5),
                  dedupeConsecutive: d.dedupeConsecutive,
                  maxVisibleTokens: d.maxVisibleTokens)
    }

    public enum Outcome: Equatable, Sendable {
        /// Nueva palabra aceptada.
        case accepted(index: Int, probability: Float)
        /// Aceptada, pero es la misma que la anterior: no se agrega.
        case repeated(index: Int)
        /// Aún no hay suficiente evidencia.
        case pending
        /// Terminó el episodio sin una palabra clara (solo lo devuelve `endEpisode`).
        case uncertain
    }

    /// - Parameter time: reloj de la ventana (s). Sin reloj se asume una ventana cada 2 cuadros a 30 FPS.
    public mutating func ingest(_ output: ModelOutput, at time: TimeInterval? = nil) -> Outcome {
        let t: TimeInterval
        if let time { t = time } else { syntheticClock += Self.nominalWindowInterval; t = syntheticClock }
        episodeInferences += 1
        guard let top = output.top, top.probability >= acceptThreshold else {
            runClass = nil; runAccepted = false
            return .pending
        }
        episodeScore[top.index, default: 0] += top.probability
        episodeVotes[top.index, default: 0] += 1

        if runClass != top.index { runClass = top.index; runStart = t; runAccepted = false }
        // La racha cuenta desde la primera ventana hasta esta, más el paso de una ventana.
        let duration = t - runStart + Self.nominalWindowInterval
        guard !runAccepted, duration >= minRunSeconds else { return .pending }
        runAccepted = true
        episodeAccepted = true
        return commit(top.index, top.probability)
    }

    /// Se llama cuando se bajan las manos o se pierde a la persona. Devuelve la palabra del episodio
    /// si no se aceptó ninguna durante él y hay una ganadora clara; `.uncertain` si hubo intento sin
    /// ganadora; `.pending` si no hubo nada que decidir.
    public mutating func endEpisode() -> Outcome {
        defer { clearEpisode() }
        guard !episodeAccepted else { return .pending }
        guard !episodeVotes.isEmpty else {
            return episodeInferences >= Self.minEpisodeInferencesForUncertain ? .uncertain : .pending
        }
        let ranked = episodeScore.sorted { $0.value != $1.value ? $0.value > $1.value : $0.key < $1.key }
        guard let best = ranked.first, (episodeVotes[best.key] ?? 0) >= minEpisodeVotes else { return .uncertain }
        let second = ranked.dropFirst().first?.value ?? 0
        guard best.value >= second * episodeMargin else { return .uncertain }
        let meanP = best.value / Float(episodeVotes[best.key] ?? 1)
        return commit(best.key, meanP)
    }

    private mutating func commit(_ index: Int, _ p: Float) -> Outcome {
        if dedupeConsecutive, tokens.last == index { return .repeated(index: index) }
        tokens.append(index)
        if tokens.count > maxVisibleTokens { tokens.removeFirst(tokens.count - maxVisibleTokens) }
        return .accepted(index: index, probability: p)
    }

    private mutating func clearEpisode() {
        episodeScore.removeAll(); episodeVotes.removeAll(); episodeAccepted = false; episodeInferences = 0
        runClass = nil; runAccepted = false
    }

    public mutating func reset(keepTokens: Bool = true) {
        clearEpisode()
        if !keepTokens { tokens.removeAll() }
    }
}
