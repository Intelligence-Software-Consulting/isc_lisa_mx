import SwiftUI
import LisaCore

/// Proponer vocabulario nuevo: palabra, significado y región; después se graban 3 tomas.
struct SuggestWordView: View {
    @Environment(ContributionStore.self) private var store
    @Environment(ContractStore.self) private var contracts
    @Environment(VocabularyCatalogStore.self) private var vocabulary
    @Environment(\.dismiss) private var dismiss
    let record: (ContributionTarget) -> Void

    @State private var word = ""
    @State private var meaning = ""
    @State private var region = ""
    @State private var sending = false
    @State private var error: String?
    @State private var existing: String?

    var body: some View {
        Form {
            Section {
                TextField("Palabra", text: $word).textInputAutocapitalization(.never)
                TextField("Qué significa", text: $meaning, axis: .vertical).lineLimit(2...4)
                TextField("Dónde se usa (región o contexto)", text: $region)
            } footer: {
                Text("Después grabarás \(store.rules.minTakesPerLabel) tomas de la seña. El equipo revisa cada propuesta antes de agregarla.")
            }
            if let existing {
                Section {
                    Text("«\(vocabulary.displayName(existing))» ya está en el vocabulario.")
                    Button("Grabar «\(vocabulary.displayName(existing))»") { dismiss(); record(.word(label: existing)) }
                }
            }
            if let error { Section { Text(error).foregroundStyle(Brand.red) } }
            Section {
                Button {
                    Task { await submit() }
                } label: {
                    HStack { Spacer(); if sending { ProgressView() } else { Text("Proponer y grabar").bold() }; Spacer() }
                }
                .disabled(sending || word.trimmingCharacters(in: .whitespaces).count < 2)
            }
        }
        .navigationTitle("Proponer palabra")
        .scrollContentBackground(.hidden)
        .background(Brand.black)
    }

    /// Mismo criterio que `slugify` en la API para avisar antes de enviar.
    private func slug(_ s: String) -> String {
        let folded = s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "es_MX")).lowercased()
        let parts = folded.split { !($0.isLetter && $0.isASCII) && !$0.isNumber }
        return parts.joined(separator: "_")
    }

    private func submit() async {
        let w = word.trimmingCharacters(in: .whitespacesAndNewlines)
        let s = slug(w)
        if contracts.labels.labels.contains(where: { $0.id == s }) || vocabulary.communityIds.contains(s) { existing = s; return }
        existing = nil
        sending = true; defer { sending = false }
        do {
            let r = try await store.suggest(word: w, meaning: meaning, region: region)
            dismiss()
            record(.suggestion(id: r.suggestionId, word: w))
        } catch {
            self.error = (error as? LocalizedError)?.errorDescription ?? "No se pudo enviar la propuesta."
        }
    }
}
