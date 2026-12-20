import Foundation

/// Catálogo público del vocabulario (`GET /api/vocabulary/catalog`): las palabras del modelo base
/// más las que la comunidad propuso y el equipo aceptó en el panel. Crece con el tiempo, así que la
/// app nunca debe fijar un número de palabras.
public struct VocabularyCatalog: Codable, Sendable, Equatable {
    public struct Word: Codable, Sendable, Equatable, Hashable, Identifiable {
        public var id: String
        public var word: String
        /// "base" (conjunto original) o "community" (propuesta aceptada).
        public var source: String
        public var signers: Int
        public var target: Int
        public var addedAt: String?

        public init(id: String, word: String, source: String, signers: Int, target: Int, addedAt: String? = nil) {
            self.id = id; self.word = word; self.source = source; self.signers = signers; self.target = target; self.addedAt = addedAt
        }
    }

    public var updatedAt: String?
    public var total: Int
    public var words: [Word]

    public init(updatedAt: String?, total: Int, words: [Word]) {
        self.updatedAt = updatedAt; self.total = total; self.words = words
    }
}

/// Una palabra tal como se muestra en Vocabulario.
public struct VocabularyEntry: Identifiable, Equatable, Hashable, Sendable {
    public enum Status: Sendable, Equatable, Hashable {
        /// El modelo instalado en este teléfono la reconoce.
        case recognized
        /// Aceptada de la comunidad: se están juntando tomas; la reconocerá un modelo futuro.
        case learning
    }

    public let id: String
    public let displayName: String
    public let status: Status
    public let isCommunity: Bool
    public let signers: Int?
    public let target: Int?

    /// Avance hacia la meta de signantes (0...1), si el servidor lo informó.
    public var progress: Double? {
        guard let signers, let target, target > 0 else { return nil }
        return min(1, Double(signers) / Double(target))
    }
}

public enum VocabularyMerge {
    /// Une las etiquetas del modelo instalado con el catálogo del servidor (si se pudo leer).
    /// "Reconoce" depende SOLO del modelo del teléfono: una palabra de la comunidad pasa a
    /// reconocida cuando llega un modelo que la incluye, sin cambiar nada más.
    public static func entries(modelLabels: [String], catalog: VocabularyCatalog?) -> [VocabularyEntry] {
        let remote = Dictionary((catalog?.words ?? []).map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        let model = Set(modelLabels)
        var out = modelLabels.map { id -> VocabularyEntry in
            let w = remote[id]
            return VocabularyEntry(id: id, displayName: w?.word ?? id.replacingOccurrences(of: "_", with: " "),
                                   status: .recognized, isCommunity: w?.source == "community",
                                   signers: w?.signers, target: w?.target)
        }
        for w in catalog?.words ?? [] where !model.contains(w.id) {
            out.append(VocabularyEntry(id: w.id, displayName: w.word, status: .learning,
                                       isCommunity: w.source == "community", signers: w.signers, target: w.target))
        }
        return out.sorted { $0.displayName.localizedStandardCompare($1.displayName) == .orderedAscending }
    }
}
