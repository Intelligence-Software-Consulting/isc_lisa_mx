import SwiftUI
import LisaCore

/// Vocabulario vivo: lo que reconoce el modelo de este teléfono y las palabras que la comunidad
/// está enseñando a LISA (aceptadas en el panel, juntando tomas para el siguiente modelo).
/// No fija un número: el catálogo crece con cada revisión.
struct VocabularyView: View {
    @Environment(ContractStore.self) private var contracts
    @Environment(VocabularyCatalogStore.self) private var catalog
    @State private var query = ""
    @State private var filter: Filter = .all

    enum Filter: String, CaseIterable, Identifiable {
        case all = "Todas", recognized = "Reconoce", learning = "Aprendiendo"
        var id: String { rawValue }
    }

    private var entries: [VocabularyEntry] { catalog.entries(modelLabels: contracts.labels.labels.map(\.id)) }

    private var filtered: [VocabularyEntry] {
        let q = query.trimmingCharacters(in: .whitespaces)
        return entries.filter { e in
            switch filter {
            case .all: return true
            case .recognized: return e.status == .recognized
            case .learning: return e.status == .learning
            }
        }.filter { q.isEmpty || $0.displayName.range(of: q, options: [.caseInsensitive, .diacriticInsensitive]) != nil }
    }

    private var learningCount: Int { entries.filter { $0.status == .learning }.count }

    var body: some View {
        List {
            Section {
                Picker("Mostrar", selection: $filter) {
                    ForEach(Filter.allCases) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                .listRowBackground(Color.clear)
            } footer: {
                Text(learningCount > 0
                     ? "Las palabras «Aprendiendo» las propuso la comunidad. LISA las reconocerá cuando juntemos suficientes tomas de distintas personas."
                     : "El vocabulario crece con las palabras que propone la comunidad.")
            }

            ForEach(filtered) { entry in
                VocabularyRow(entry: entry)
            }
        }
        .overlay {
            if filtered.isEmpty {
                if query.isEmpty { ContentUnavailableView("Sin palabras aquí todavía", systemImage: "text.book.closed") }
                else { ContentUnavailableView.search(text: query) }
            }
        }
        .searchable(text: $query, prompt: "Buscar seña")
        .refreshable { await catalog.refresh() }
        .task { await catalog.refresh() }
        .navigationTitle("Vocabulario")
        .scrollContentBackground(.hidden)
        .background(Brand.black)
    }
}

private struct VocabularyRow: View {
    let entry: VocabularyEntry

    var body: some View {
        HStack(spacing: 12) {
            Text(entry.displayName).font(.body)
            Spacer()
            if entry.status == .learning {
                VStack(alignment: .trailing, spacing: 4) {
                    Label("Aprendiendo", systemImage: "person.3.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Brand.muted)
                    if let p = entry.progress, let s = entry.signers, let t = entry.target {
                        ProgressView(value: p).frame(width: 90).tint(Brand.red)
                            .accessibilityLabel("\(s) de \(t) signantes")
                    }
                }
            } else if entry.isCommunity {
                Image(systemName: "person.3.fill").font(.caption).foregroundStyle(Brand.muted)
                    .accessibilityLabel("Aportada por la comunidad")
            }
        }
        .accessibilityElement(children: .combine)
    }
}
