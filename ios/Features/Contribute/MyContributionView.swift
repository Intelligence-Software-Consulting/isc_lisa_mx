import SwiftUI
import LisaCore

/// Clips enviados (con borrado uno a uno), propuestas, cerrar sesión y retirar la participación.
struct MyContributionView: View {
    @Environment(ContributionStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var confirmRevoke = false
    @State private var confirmSignOut = false
    @State private var working = false

    private struct ClipGroup: Identifiable { let name: String; let clips: [ContributedClip]; var id: String { name } }

    private var groups: [ClipGroup] {
        let byKey = Dictionary(grouping: store.clips) { c -> String in
            c.kind == .suggestion ? (store.suggestions.first { $0.id == c.suggestionId }?.word ?? c.suggestionId ?? "propuesta")
                                  : (c.label ?? "")
        }
        return byKey.sorted { $0.key.localizedStandardCompare($1.key) == .orderedAscending }
            .map { ClipGroup(name: $0.key, clips: $0.value.sorted { ($0.take ?? 0) < ($1.take ?? 0) }) }
    }

    var body: some View {
        List {
            Section {
                LabeledContent("Código de contribuyente", value: store.session?.contributor?.contributorCode ?? "")
                LabeledContent("Tomas enviadas", value: "\(store.summary.totalTakes)")
                LabeledContent("Palabras completas", value: "\(store.summary.completeLabels)")
            }

            Section {
                if store.clips.isEmpty {
                    Text("Aún no has enviado tomas.").foregroundStyle(Brand.muted)
                }
                ForEach(groups) { g in
                    DisclosureGroup("\(g.name) · \(g.clips.count) toma(s)") {
                        ForEach(g.clips) { c in
                            Text("Toma \(c.take ?? 0)").swipeActions {
                                Button("Borrar", role: .destructive) { Task { await store.deleteClip(c) } }
                            }
                        }
                    }
                }
            } header: { Text("Mis tomas") } footer: { Text("Desliza una toma para borrarla del servidor.") }

            if !store.suggestions.isEmpty {
                Section("Mis propuestas") {
                    ForEach(store.suggestions) { s in
                        LabeledContent(s.word, value: s.statusText)
                    }
                }
            }

            Section {
                Button("Cerrar sesión") { confirmSignOut = true }
                Button("Retirar mi participación", role: .destructive) { confirmRevoke = true }
                    .disabled(working)
            } footer: {
                Text("Al retirarte borramos tus tomas y tu registro de inmediato; las copias de respaldo se eliminan en un máximo de 30 días. Los modelos ya publicados no se pueden modificar.")
            }
        }
        .navigationTitle("Mi contribución")
        .scrollContentBackground(.hidden)
        .background(Brand.black)
        .confirmationDialog("¿Retirar tu participación?", isPresented: $confirmRevoke, titleVisibility: .visible) {
            Button("Retirar y borrar mis tomas", role: .destructive) {
                Task {
                    working = true
                    if await store.revoke() { dismiss() }
                    working = false
                }
            }
        } message: {
            Text("Se borran todas tus tomas, tu conteo y tu registro. No se puede deshacer.")
        }
        .confirmationDialog("¿Cerrar sesión?", isPresented: $confirmSignOut, titleVisibility: .visible) {
            Button("Cerrar sesión", role: .destructive) { Task { await store.signOut(); dismiss() } }
        } message: {
            Text(store.pending.isEmpty ? "Tus tomas enviadas se conservan." : "Las \(store.pending.count) toma(s) que aún no se envían se borrarán del teléfono.")
        }
    }
}
