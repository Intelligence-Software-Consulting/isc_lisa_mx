import Foundation

/// Asistente de registro nativo: mismos campos, opciones y validaciones que `web/site/registro.html`
/// y `validateRegistration` en `web/api/src/shared/logic.js`. El servidor vuelve a validar todo.
public struct RegistrationForm: Equatable, Sendable {
    public enum Ruta: String, CaseIterable, Sendable, Identifiable {
        case signante, ambos, apoyo
        public var id: String { rawValue }
        public var title: String {
            switch self {
            case .signante: return "Como signante"
            case .ambos: return "Como signante y con una aportación"
            case .apoyo: return "Solo con una aportación"
            }
        }
        public var isSigner: Bool { self != .apoyo }
    }

    public struct Option: Hashable, Sendable, Identifiable {
        public let value: String
        public let title: String
        public var id: String { value }
        init(_ value: String, _ title: String? = nil) { self.value = value; self.title = title ?? value }
    }

    public static let estados: [String] = [
        "Aguascalientes", "Baja California", "Baja California Sur", "Campeche", "Chiapas", "Chihuahua",
        "Ciudad de México", "Coahuila", "Colima", "Durango", "Estado de México", "Guanajuato", "Guerrero",
        "Hidalgo", "Jalisco", "Michoacán", "Morelos", "Nayarit", "Nuevo León", "Oaxaca", "Puebla", "Querétaro",
        "Quintana Roo", "San Luis Potosí", "Sinaloa", "Sonora", "Tabasco", "Tamaulipas", "Tlaxcala", "Veracruz",
        "Yucatán", "Zacatecas", "Vivo fuera de México",
    ]
    public static let edades: [Option] = ["18 a 24", "25 a 34", "35 a 44", "45 a 59", "60 o más"].map { Option($0) }
    public static let relaciones: [Option] = [
        Option("sorda", "Soy una persona sorda"), Option("hipoacusia", "Tengo hipoacusia"),
        Option("coda", "Soy hija o hijo de personas sordas"), Option("interprete", "Soy intérprete de LSM"),
        Option("estudiante", "Estoy aprendiendo LSM"), Option("otra", "Otra"),
    ]
    public static let anios: [Option] = ["Menos de 2", "2 a 5", "6 a 10", "Más de 10", "Desde siempre"].map { Option($0) }
    public static let manos: [Option] = [Option("derecha", "Derecha"), Option("izquierda", "Izquierda"), Option("ambas", "Ambas")]

    /// Consentimientos: id del servidor, si es obligatorio para signantes.
    public enum Consent: String, CaseIterable, Sendable, Identifiable {
        case privacy, imageTraining = "image_training", contributionTerms = "contribution_terms"
        case imagePromotion = "image_promotion", publicCredit = "public_credit", newsletter
        public var id: String { rawValue }
        public func isRequired(for ruta: Ruta) -> Bool {
            switch self {
            case .privacy: return true
            case .imageTraining, .contributionTerms: return ruta.isSigner
            default: return false
            }
        }
    }

    public var ruta: Ruta = .signante
    public var nombre = ""
    public var estado = ""
    public var edad = ""
    public var relacion = ""
    public var anios = ""
    public var mano = ""
    public var comunidad = ""
    public var monto = "50"
    public var mayorDeEdad = false
    public var consents: Set<Consent> = []

    public init() {}

    /// Primer problema que impide enviar, con el mismo texto que el servidor; `nil` si está completo.
    public var problem: String? {
        if nombre.trimmingCharacters(in: .whitespacesAndNewlines).count < 2 { return "Escribe tu nombre." }
        if !Self.estados.contains(estado) { return "Elige un estado válido." }
        if edad.isEmpty { return "Elige tu rango de edad." }
        if ruta.isSigner && relacion.isEmpty { return "Cuéntanos tu relación con la LSM." }
        if !mayorDeEdad { return "Solo pueden participar personas mayores de 18 años." }
        if Consent.allCases.contains(where: { $0.isRequired(for: ruta) && !consents.contains($0) }) {
            return "Faltan consentimientos obligatorios."
        }
        return nil
    }

    public var isComplete: Bool { problem == nil }

    /// Cuerpo de `POST /api/app/register`.
    public func body(consentVersion: String) -> RegistrationBody {
        func opt(_ s: String) -> String? { s.isEmpty ? nil : s }
        return RegistrationBody(
            ruta: ruta.rawValue,
            perfil: .init(nombre: nombre.trimmingCharacters(in: .whitespacesAndNewlines), estado: estado, edad: edad,
                          relacion: ruta.isSigner ? opt(relacion) : nil, anios: ruta.isSigner ? opt(anios) : nil,
                          mano: ruta.isSigner ? opt(mano) : nil,
                          comunidad: opt(comunidad.trimmingCharacters(in: .whitespacesAndNewlines)),
                          monto: ruta == .signante ? nil : monto, mayorDeEdad: mayorDeEdad),
            consents: Consent.allCases.map { .init(id: $0.rawValue, granted: consents.contains($0), version: consentVersion) })
    }
}

public struct RegistrationBody: Codable, Sendable, Equatable {
    public struct Perfil: Codable, Sendable, Equatable {
        public var nombre: String
        public var estado: String
        public var edad: String
        public var relacion: String?
        public var anios: String?
        public var mano: String?
        public var comunidad: String?
        public var monto: String?
        public var mayorDeEdad: Bool
    }
    public struct ConsentEntry: Codable, Sendable, Equatable {
        public var id: String
        public var granted: Bool
        public var version: String
    }
    public var ruta: String
    public var perfil: Perfil
    public var consents: [ConsentEntry]
}
