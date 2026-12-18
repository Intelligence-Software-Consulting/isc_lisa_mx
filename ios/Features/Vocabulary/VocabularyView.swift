import SwiftUI
import LisaCore

/// Las 150 clases reales del modelo, en el orden del contrato. Sin videos ni definiciones
/// hasta tener material verificado (hito 5).
struct VocabularyView: View {
    @Environment(ContractStore.self) private var contracts
    @State private var query = ""

    private var filtered: [LabelSet.Label] {
        let all = contracts.labels.labels.sorted { $0.displayName.localizedStandardCompare($1.displayName) == .orderedAscending }
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return all }
        return all.filter { $0.displayName.range(of: q, options: [.caseInsensitive, .diacriticInsensitive]) != nil }
    }

    var body: some View {
        List(filtered) { label in
            Text(label.displayName).font(.body)
        }
        .overlay {
            if filtered.isEmpty { ContentUnavailableView.search(text: query) }
        }
        .searchable(text: $query, prompt: "Buscar seña")
        .navigationTitle("Vocabulario (\(contracts.labels.count))")
        .scrollContentBackground(.hidden)
        .background(Brand.black)
    }
}
