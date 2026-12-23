import Foundation

// Tipos de la API de contribución (web/api). Contrato compartido con Android:
// contracts/contribution_contract.v1.json. Los nombres de campo son los mismos que devuelve el servidor.

/// Reglas que el servidor aplica y devuelve en `GET /api/app/session -> rules`.
/// Si el servidor no manda algún campo, se usa el valor del contrato v1.
public struct ContributionRules: Codable, Sendable, Equatable {
    public var minTakesPerLabel: Int
    public var maxTakesPerLabel: Int
    public var targetSignersPerLabel: Int
    public var minDurationMs: Int
    public var maxDurationMs: Int
    /// Cuadros CON PUNTOS por segundo (ya no se graba video).
    public var minFps: Double
    public var minValidFrameRatio: Double
    public var consentVersion: String

    public init(minTakesPerLabel: Int = 3, maxTakesPerLabel: Int = 3, targetSignersPerLabel: Int = 10,
                minDurationMs: Int = 800, maxDurationMs: Int = 4000, minFps: Double = 15,
                minValidFrameRatio: Double = 0.8, consentVersion: String = "2026-12-23") {
        self.minTakesPerLabel = minTakesPerLabel; self.maxTakesPerLabel = maxTakesPerLabel
        self.targetSignersPerLabel = targetSignersPerLabel
        self.minDurationMs = minDurationMs; self.maxDurationMs = maxDurationMs
        self.minFps = minFps; self.minValidFrameRatio = minValidFrameRatio
        self.consentVersion = consentVersion
    }

    public static let v1 = ContributionRules()

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let d = ContributionRules.v1
        minTakesPerLabel = try c.decodeIfPresent(Int.self, forKey: .minTakesPerLabel) ?? d.minTakesPerLabel
        maxTakesPerLabel = try c.decodeIfPresent(Int.self, forKey: .maxTakesPerLabel) ?? d.maxTakesPerLabel
        targetSignersPerLabel = try c.decodeIfPresent(Int.self, forKey: .targetSignersPerLabel) ?? d.targetSignersPerLabel
        minDurationMs = try c.decodeIfPresent(Int.self, forKey: .minDurationMs) ?? d.minDurationMs
        maxDurationMs = try c.decodeIfPresent(Int.self, forKey: .maxDurationMs) ?? d.maxDurationMs
        minFps = try c.decodeIfPresent(Double.self, forKey: .minFps) ?? d.minFps
        minValidFrameRatio = try c.decodeIfPresent(Double.self, forKey: .minValidFrameRatio) ?? d.minValidFrameRatio
        consentVersion = try c.decodeIfPresent(String.self, forKey: .consentVersion) ?? d.consentVersion
    }
}

/// Registro del contribuyente tal como lo devuelve `view()` en contributors.js.
public struct Contributor: Codable, Sendable, Equatable {
    public var contributorCode: String
    public var ruta: String
    public var status: String
    public var consentVersion: String?
    public var needsConsent: Bool?
    public var promoAllowed: Bool?
}

public struct AppSession: Codable, Sendable, Equatable {
    public var contributor: Contributor?
    public var rules: ContributionRules
}

/// Qué puede hacer la persona según su registro.
public enum ContributorStatus: Equatable, Sendable {
    case notRegistered
    case needsConsent
    case pending
    case supporterOnly
    case active

    public init(_ c: Contributor?, rules: ContributionRules) {
        guard let c, c.status != "revoked" else { self = .notRegistered; return }
        if c.needsConsent == true || (c.consentVersion != nil && c.consentVersion != rules.consentVersion) {
            self = .needsConsent
        } else if c.status == "pending" {
            self = .pending
        } else if c.ruta == "apoyo" || c.status == "supporter" {
            self = .supporterOnly
        } else {
            self = .active
        }
    }
}

public struct Assignment: Codable, Sendable, Equatable, Identifiable {
    public var label: String
    public var signers: Int
    public var myTakes: Int
    public var takesNeeded: Int
    public var id: String { label }
}

public struct AssignmentsResponse: Codable, Sendable, Equatable {
    public var assignments: [Assignment]
    public var minTakes: Int?
}

public enum ClipKind: String, Codable, Sendable { case vocabulary, suggestion }

/// Cuerpo de `POST /api/app/uploads`.
public struct UploadRequest: Codable, Sendable, Equatable {
    public var kind: ClipKind
    public var label: String?
    public var suggestionId: String?
    public var durationMs: Int
    public var fps: Double
    public var validFrameRatio: Double
    public var device: String
    public var appVersion: String
    /// Tamaño de la imagen analizada y cámara: el servidor los guarda junto al CSV
    /// (la proporción hace falta para normalizar los puntos al entrenar).
    public var imageWidth: Int?
    public var imageHeight: Int?
    public var camera: String?

    public init(kind: ClipKind, label: String? = nil, suggestionId: String? = nil, durationMs: Int, fps: Double,
                validFrameRatio: Double, device: String, appVersion: String,
                imageWidth: Int? = nil, imageHeight: Int? = nil, camera: String? = nil) {
        self.kind = kind; self.label = label; self.suggestionId = suggestionId
        self.durationMs = durationMs; self.fps = fps; self.validFrameRatio = validFrameRatio
        self.device = device; self.appVersion = appVersion
        self.imageWidth = imageWidth; self.imageHeight = imageHeight; self.camera = camera
    }
}

public struct UploadTicket: Codable, Sendable, Equatable {
    public var uploadId: String
    public var take: Int
    /// Única URL de subida: el CSV de puntos. No existe URL de video.
    public var keypointsUrl: String
    public var expiresInSeconds: Int?
}

public struct LabelProgress: Codable, Sendable, Equatable {
    public var signers: Int?
    public var communitySigners: Int?
    public var baselineSigners: Int?
    public var target: Int?
    public var pct: Int?
    public var totalTakes: Int?
}

public struct CommitResult: Codable, Sendable, Equatable {
    public var status: String
    public var take: Int?
    public var myTakes: Int?
    public var labelComplete: Bool?
    public var progress: LabelProgress?
    /// Id del clip en el servidor (lo agrega la app; sirve para borrarlo después).
    public var uploadId: String?
}

public struct ContributedClip: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var kind: ClipKind
    public var label: String?
    public var suggestionId: String?
    public var take: Int?
    public var createdAt: String?

    public init(id: String, kind: ClipKind, label: String?, suggestionId: String?, take: Int?, createdAt: String?) {
        self.id = id; self.kind = kind; self.label = label; self.suggestionId = suggestionId
        self.take = take; self.createdAt = createdAt
    }
}

public struct ClipsResponse: Codable, Sendable { public var clips: [ContributedClip] }

public struct WordSuggestion: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var word: String
    public var status: String
    public var createdAt: String?

    public init(id: String, word: String, status: String, createdAt: String?) {
        self.id = id; self.word = word; self.status = status; self.createdAt = createdAt
    }

    /// Texto del estado para mostrar.
    public var statusText: String {
        switch status {
        case "pending_takes": return "Faltan tomas"
        case "pending_review", "review": return "En revisión"
        case "accepted": return "Aceptada"
        case "rejected": return "No aceptada"
        default: return "En revisión"
        }
    }
}

public struct SuggestionsResponse: Codable, Sendable { public var suggestions: [WordSuggestion] }

public struct SuggestionCreated: Codable, Sendable, Equatable {
    public var suggestionId: String
    public var minTakes: Int?
}

public struct RegistrationResult: Codable, Sendable, Equatable {
    public var contributorCode: String
    public var ruta: String
    public var status: String
}

public struct VocabularyProgress: Codable, Sendable {
    public struct Row: Codable, Sendable { public var label: String; public var signers: Int; public var target: Int }
    public var labels: [Row]
    public var target: Int?
}

/// Resumen de la contribución propia, calculado con `GET /api/app/clips`.
public struct ContributionSummary: Equatable, Sendable {
    public var takesByLabel: [String: Int]
    public var takesBySuggestion: [String: Int]
    public var completeLabels: Int
    public var totalTakes: Int

    public init(clips: [ContributedClip], minTakes: Int) {
        var byLabel: [String: Int] = [:], bySuggestion: [String: Int] = [:]
        for c in clips {
            switch c.kind {
            case .vocabulary: if let l = c.label, !l.isEmpty { byLabel[l, default: 0] += 1 }
            case .suggestion: if let s = c.suggestionId, !s.isEmpty { bySuggestion[s, default: 0] += 1 }
            }
        }
        takesByLabel = byLabel
        takesBySuggestion = bySuggestion
        completeLabels = byLabel.values.filter { $0 >= minTakes }.count
        totalTakes = clips.count
    }
}
