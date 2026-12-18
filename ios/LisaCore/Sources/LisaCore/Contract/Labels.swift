import Foundation

/// Etiquetas del modelo en el orden exacto de salida (`contracts/labels.v1.json`).
public struct LabelSet: Decodable, Sendable, Equatable {
    public let contractVersion: String
    public let count: Int
    public let labels: [Label]

    enum CodingKeys: String, CodingKey {
        case contractVersion = "contract_version"
        case count, labels
    }

    public struct Label: Decodable, Sendable, Equatable, Identifiable, Hashable {
        public let index: Int
        public let id: String

        /// Texto para mostrar. Hoy es el mismo identificador; las etiquetas
        /// amigables (acentos, categorías) llegarán en el hito 5 desde un archivo verificado.
        public var displayName: String { id }
    }

    public static func load(from data: Data) throws -> LabelSet {
        let set = try JSONDecoder().decode(LabelSet.self, from: data)
        guard set.labels.count == set.count,
              set.labels.enumerated().allSatisfy({ $0.offset == $0.element.index }) else {
            throw ContractError.invalid("labels.v1.json: índices fuera de orden o conteo incorrecto")
        }
        return set
    }

    public subscript(index: Int) -> Label? {
        labels.indices.contains(index) ? labels[index] : nil
    }
}
