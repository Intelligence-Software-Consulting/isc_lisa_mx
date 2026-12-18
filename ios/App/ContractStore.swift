import Foundation
import Observation
import LisaCore

/// Contratos versionados empaquetados en la app (los mismos JSON que usará Android).
@Observable
final class ContractStore {
    let model: ModelContract
    let labels: LabelSet
    let framing: FramingGuidance

    init(model: ModelContract, labels: LabelSet, framing: FramingGuidance) {
        self.model = model; self.labels = labels; self.framing = framing
    }

    static func load(bundle: Bundle = .main) throws -> ContractStore {
        func data(_ name: String) throws -> Data {
            guard let url = bundle.url(forResource: name, withExtension: "json") else {
                throw ContractError.invalid("falta \(name).json en el bundle")
            }
            return try Data(contentsOf: url)
        }
        let model = try ModelContract.load(from: data("model_contract.v1"))
        try model.validate()
        let labels = try LabelSet.load(from: data("labels.v1"))
        guard labels.count == model.labels.count else {
            throw ContractError.invalid("el número de etiquetas no coincide con el modelo")
        }
        let framing = try FramingGuidance.load(from: data("framing_guidance.v1"))
        return ContractStore(model: model, labels: labels, framing: framing)
    }

    /// Un contrato roto es un error de empaquetado, no algo que el usuario pueda arreglar.
    static func loadOrCrashInDebug() -> ContractStore {
        do { return try load() } catch { fatalError("Contratos inválidos: \(error)") }
    }
}
