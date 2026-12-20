import Foundation
import Observation
import LisaCore

/// Vocabulario que muestra la app: las palabras del modelo instalado más las que la comunidad
/// propuso y el equipo aceptó. Se guarda una copia local para verlo sin conexión.
@MainActor
@Observable
final class VocabularyCatalogStore {
    private(set) var catalog: VocabularyCatalog?
    private(set) var isLoading = false
    private(set) var lastError: String?

    private let client: ContributionClient
    private let cacheURL: URL

    init(baseURL: URL = AppConfig.apiBaseURL) {
        // El catálogo es público: nunca se pide token.
        client = ContributionClient(baseURL: baseURL) { throw ContributionError.unauthorized("Sin sesión") }
        cacheURL = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("vocabulary_catalog.json")
        if let data = try? Data(contentsOf: cacheURL) {
            catalog = try? JSONDecoder().decode(VocabularyCatalog.self, from: data)
        }
    }

    func entries(modelLabels: [String]) -> [VocabularyEntry] {
        VocabularyMerge.entries(modelLabels: modelLabels, catalog: catalog)
    }

    /// Ids de palabras aceptadas de la comunidad (para saber si una propuesta ya existe).
    var communityIds: Set<String> { Set(catalog?.words.filter { $0.source == "community" }.map(\.id) ?? []) }

    /// Nombre visible de una palabra (con acentos y mayúsculas si viene de la comunidad).
    func displayName(_ id: String) -> String {
        catalog?.words.first { $0.id == id }?.word ?? id.replacingOccurrences(of: "_", with: " ")
    }

    func refresh() async {
        guard !isLoading else { return }
        isLoading = true
        defer { isLoading = false }
        do {
            let c = try await client.catalog()
            catalog = c
            lastError = nil
            if let data = try? JSONEncoder().encode(c) { try? data.write(to: cacheURL, options: .atomic) }
        } catch {
            lastError = (error as? LocalizedError)?.errorDescription ?? "No se pudo actualizar el vocabulario."
        }
    }
}
