import Foundation

/// Calificación de una frase reconocida: al terminarla, la persona marca cada palabra como
/// acertada (✓) o no (✗). Es opcional y anónima: solo viajan el id de la palabra, si acertó,
/// la versión del modelo y la plataforma. Nunca imagen, puntos ni cuenta.
///
/// Con estas calificaciones se mide qué tan bien reconoce cada palabra en uso real; esa medida
/// decide los puntos del ranking de contribuidores (utilidad para el modelo, no volumen).
/// Contrato: `POST /api/feedback` (web/api/src/functions/feedback.js).
public struct RecognitionFeedback: Codable, Sendable, Equatable {
    public struct Item: Codable, Sendable, Equatable {
        public var label: String
        public var correct: Bool
        public init(label: String, correct: Bool) { self.label = label; self.correct = correct }
    }

    public var modelId: String
    public var platform: String
    public var appVersion: String
    public var items: [Item]

    public init(modelId: String, platform: String = "ios", appVersion: String, items: [Item]) {
        self.modelId = modelId; self.platform = platform; self.appVersion = appVersion; self.items = items
    }
}

/// Palabras de una frase y lo que la persona marcó en cada una.
public struct FeedbackDraft: Sendable, Equatable {
    public enum Mark: Sendable, Equatable { case unmarked, correct, wrong }

    public struct Word: Sendable, Equatable, Identifiable {
        /// Posición en la frase (la misma palabra puede salir dos veces).
        public let id: Int
        public let label: String
        public let displayName: String
        public var mark: Mark = .unmarked
        public init(id: Int, label: String, displayName: String) { self.id = id; self.label = label; self.displayName = displayName }
    }

    public var words: [Word]

    public init(labels: [(id: String, displayName: String)]) {
        words = labels.enumerated().map { Word(id: $0.offset, label: $0.element.id, displayName: $0.element.displayName) }
    }

    public mutating func mark(_ wordId: Int, _ mark: Mark) {
        guard let i = words.firstIndex(where: { $0.id == wordId }) else { return }
        words[i].mark = words[i].mark == mark ? .unmarked : mark // tocar de nuevo desmarca
    }

    public var markedCount: Int { words.filter { $0.mark != .unmarked }.count }

    /// Solo las palabras marcadas; `nil` si no marcó ninguna (no se envía nada).
    public func feedback(modelId: String, appVersion: String, platform: String = "ios") -> RecognitionFeedback? {
        let items = words.compactMap { w -> RecognitionFeedback.Item? in
            switch w.mark {
            case .unmarked: return nil
            case .correct: return .init(label: w.label, correct: true)
            case .wrong: return .init(label: w.label, correct: false)
            }
        }
        guard !items.isEmpty else { return nil }
        return RecognitionFeedback(modelId: modelId, platform: platform, appVersion: appVersion, items: Array(items.prefix(30)))
    }
}

/// Envía calificaciones a la API sin cuenta ni token.
public struct FeedbackClient: Sendable {
    public let baseURL: URL
    let transport: HTTPTransport

    public init(baseURL: URL, transport: HTTPTransport = URLSessionTransport()) {
        self.baseURL = baseURL; self.transport = transport
    }

    public func send(_ feedback: RecognitionFeedback) async throws {
        var r = URLRequest(url: baseURL.appendingPathComponent("api/feedback"), timeoutInterval: 20)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = try JSONEncoder().encode(feedback)
        let (_, http) = try await transport.send(r)
        guard (200..<300).contains(http.statusCode) else { throw ContributionError.transient("No se pudo enviar la calificación (\(http.statusCode)).") }
    }
}
