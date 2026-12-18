import SwiftUI
import LisaCore

/// «Practica una seña»: eliges una palabra, la signas y LISA te dice si la reconoció.
/// Verificar una sola palabra es mucho más fácil para el modelo que adivinar entre 150,
/// así que es la mejor primera experiencia mientras crece la comunidad de signantes.
struct PracticeView: View {
    @Environment(ContractStore.self) private var contracts
    @State private var query = ""
    @State private var target: LabelSet.Label?

    private var filtered: [LabelSet.Label] {
        let all = contracts.labels.labels.sorted { $0.displayName.localizedStandardCompare($1.displayName) == .orderedAscending }
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return all }
        return all.filter { $0.displayName.range(of: q, options: [.caseInsensitive, .diacriticInsensitive]) != nil }
    }

    var body: some View {
        List {
            Section {
                ForEach(filtered) { label in
                    Button { target = label } label: {
                        HStack {
                            Text(label.displayName).font(.body).foregroundStyle(Brand.white)
                            Spacer()
                            Image(systemName: "camera.viewfinder").foregroundStyle(Brand.muted).accessibilityHidden(true)
                        }
                    }
                    .accessibilityHint("Abre la cámara para practicar esta seña")
                }
            } header: {
                Text("Elige una palabra y sígnala frente a la cámara. LISA te dirá si la reconoció.")
                    .textCase(nil)
            }
        }
        .overlay { if filtered.isEmpty { ContentUnavailableView.search(text: query) } }
        .searchable(text: $query, prompt: "Buscar seña")
        .navigationTitle("Practica una seña")
        .scrollContentBackground(.hidden)
        .background(Brand.black)
        .fullScreenCover(item: $target) { label in
            RecognizeView(practiceTarget: label)
        }
    }
}
