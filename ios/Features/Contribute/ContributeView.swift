import AuthenticationServices
import SwiftUI
import LisaCore

/// «Contribuir con mis señas»: entrar, registrarse (o usar el registro hecho en lisa.iscit.com.mx),
/// grabar palabras del vocabulario, proponer palabras nuevas y administrar lo enviado.
struct ContributeView: View {
    @Environment(ContributionStore.self) private var store
    @Environment(AuthManager.self) private var auth
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        Group {
            if auth.isRestoring {
                ProgressView().tint(Brand.white).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if !auth.isSignedIn || auth.needsReauth {
                SignInPanel()
            } else if let status = store.status {
                switch status {
                case .notRegistered: RegistrationView(mode: .new)
                case .needsConsent: RegistrationView(mode: .consentUpdate)
                case .supporterOnly: SupporterOnlyView()
                case .pending: InfoState(icon: "hourglass", title: "Tu registro está en revisión",
                                         text: "Te avisaremos por correo cuando puedas grabar señas. ¡Gracias por sumarte!")
                case .active: ContributorDashboard()
                }
            } else if let error = store.errorMessage {
                InfoState(icon: "wifi.exclamationmark", title: "No pudimos conectar", text: error,
                          action: ("Reintentar", { Task { await store.refresh() } }))
            } else {
                ProgressView("Cargando…").tint(Brand.white).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .navigationTitle("Contribuir")
        .navigationBarTitleDisplayMode(.inline)
        .background(Brand.black.ignoresSafeArea())
        .task(id: auth.isSignedIn && !auth.needsReauth) {
            if auth.isSignedIn && !auth.needsReauth { await store.refresh() }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active, store.status == .active { Task { await store.retryPending() } }
        }
    }
}

// MARK: Entrar

private struct SignInPanel: View {
    @Environment(AuthManager.self) private var auth
    @Environment(ContributionStore.self) private var store
    @State private var error: String?
    @State private var busy = false

    var body: some View {
        ScrollView {
            VStack(spacing: 22) {
                Image(systemName: "hands.and.sparkles").font(.system(size: 52)).foregroundStyle(Brand.white)
                    .padding(.top, 24).accessibilityHidden(true)
                if let notice = store.deletedNotice {
                    Label(notice, systemImage: "checkmark.circle.fill")
                        .font(.callout).foregroundStyle(Brand.white)
                        .padding(16).frame(maxWidth: .infinity, alignment: .leading)
                        .background(Brand.surface, in: RoundedRectangle(cornerRadius: 14))
                }
                Text(auth.needsReauth ? "Confirma tu cuenta" : "Enséñale a LISA con tus señas")
                    .font(.title2.bold()).multilineTextAlignment(.center)
                Text(auth.needsReauth
                     ? "Por seguridad, vuelve a entrar para seguir grabando y enviando tus tomas."
                     : "Graba tres tomas de cada palabra para que LISA entienda a más personas. Si ya te registraste en lisa.iscit.com.mx, entra con la misma cuenta de Google.")
                    .font(.body).foregroundStyle(Brand.muted).multilineTextAlignment(.center)

                VStack(spacing: 12) {
                    // Siempre visible: es la misma cuenta del registro web. Si falta el ID de cliente
                    // (GOOGLE_IOS_CLIENT_ID en project.yml), al tocarlo explica que aún no está configurado.
                    Button {
                        Task { await run { try await auth.signInWithGoogle() } }
                    } label: {
                        Label("Continuar con Google", systemImage: "g.circle.fill")
                    }
                    .buttonStyle(PrimaryButtonStyle())
                    SignInWithAppleButton(.continue) { request in
                        auth.configureAppleRequest(request)
                    } onCompletion: { result in
                        do { try auth.handleApple(result) }
                        catch let e as ASAuthorizationError where e.code == .canceled { }
                        catch { self.error = (error as? LocalizedError)?.errorDescription ?? "No se pudo entrar con Apple." }
                    }
                    .signInWithAppleButtonStyle(.white)
                    .frame(height: 56)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                }
                .disabled(busy)

                if let error {
                    Text(error).font(.callout).foregroundStyle(Brand.red).multilineTextAlignment(.center)
                }
                if auth.isSignedIn {
                    Button("Cerrar sesión") { Task { await store.signOut() } }
                        .font(.callout).foregroundStyle(Brand.muted)
                }
                Link("Aviso de privacidad", destination: AppConfig.legal("privacidad"))
                    .font(.footnote).foregroundStyle(Brand.muted)
            }
            .padding(24)
        }
    }

    private func run(_ action: () async throws -> Void) async {
        busy = true; defer { busy = false }
        do { try await action(); error = nil }
        catch { self.error = (error as? LocalizedError)?.errorDescription ?? "No se pudo entrar. Intenta de nuevo." }
    }
}

// MARK: Estados

struct InfoState: View {
    let icon: String
    let title: String
    let text: String
    var action: (String, () -> Void)?

    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: icon).font(.system(size: 44)).accessibilityHidden(true)
            Text(title).font(.title3.bold()).multilineTextAlignment(.center)
            Text(text).foregroundStyle(Brand.muted).multilineTextAlignment(.center)
            if let action {
                Button(action.0, action: action.1).buttonStyle(PrimaryButtonStyle()).frame(maxWidth: 280)
            }
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .foregroundStyle(Brand.white)
    }
}

private struct SupporterOnlyView: View {
    @State private var showForm = false
    var body: some View {
        if showForm {
            RegistrationView(mode: .becomeSigner)
        } else {
            InfoState(icon: "heart", title: "Te registraste para apoyar con una aportación",
                      text: "Para grabar señas necesitamos tu consentimiento de uso de tus señas y los términos de contribución.",
                      action: ("Quiero grabar señas también", { showForm = true }))
        }
    }
}

// MARK: Panel del signante

private struct ContributorDashboard: View {
    @Environment(ContributionStore.self) private var store
    @Environment(ContractStore.self) private var contracts
    @Environment(VocabularyCatalogStore.self) private var vocabulary
    @State private var recording: ContributionTarget?

    /// Solo el avance propio; la cobertura por palabra (signantes) vive en /admin.
    private func myProgress(_ label: String) -> String {
        let done = store.myTakes(label: label), needed = store.rules.minTakesPerLabel
        return done >= needed ? "Completa ✓" : "\(done) de \(needed) tomas"
    }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 6) {
                    Text(store.session?.contributor?.contributorCode ?? "").font(.caption.monospaced()).foregroundStyle(Brand.muted)
                    Text("\(store.summary.completeLabels) palabras completas · \(store.summary.totalTakes) tomas")
                        .font(.headline)
                    Text("Cada palabra necesita \(store.rules.minTakesPerLabel) tomas tuyas.")
                        .font(.footnote).foregroundStyle(Brand.muted)
                }
                .padding(.vertical, 4)
                .accessibilityElement(children: .combine)
            }

            if !store.pending.isEmpty {
                Section {
                    ForEach(store.pending) { p in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(p.title).font(.body)
                            Text(p.lastError ?? "Esperando conexión").font(.caption).foregroundStyle(Brand.muted)
                        }
                        .swipeActions {
                            Button("Descartar", role: .destructive) { Task { await store.discardPending(p.id) } }
                        }
                    }
                    Button("Reintentar envío") { Task { await store.retryPending() } }
                } header: { Text("Tomas por enviar") }
            }

            Section {
                ForEach(store.assignments) { a in
                    Button { recording = .word(label: a.label) } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(vocabulary.displayName(a.label)).font(.body).foregroundStyle(Brand.white)
                                Text(myProgress(a.label))
                                    .font(.caption).foregroundStyle(Brand.muted)
                            }
                            Spacer()
                            TakeDots(done: store.myTakes(label: a.label), needed: store.rules.minTakesPerLabel)
                        }
                    }
                    .accessibilityHint("Abre la cámara para grabar esta palabra")
                }
                NavigationLink {
                    WordPickerView { recording = .word(label: $0) }
                } label: { Label("Buscar otra palabra", systemImage: "magnifyingglass") }
            } header: {
                Text("Mis palabras")
            } footer: {
                Text("Primero las que dejaste a medias y luego las que más le hacen falta a LISA.")
            }

            Section {
                NavigationLink {
                    SuggestWordView { recording = $0 }
                } label: { Label("Proponer una palabra nueva", systemImage: "plus.bubble") }
                ForEach(store.suggestions.filter { $0.status == "pending_takes" }) { s in
                    Button { recording = .suggestion(id: s.id, word: s.word) } label: {
                        HStack {
                            Text(s.word).foregroundStyle(Brand.white)
                            Spacer()
                            TakeDots(done: store.myTakes(suggestion: s.id), needed: store.rules.minTakesPerLabel)
                        }
                    }
                }
            } header: { Text("Vocabulario nuevo") }

            Section {
                NavigationLink { MyContributionView() } label: { Label("Mi contribución", systemImage: "person.crop.circle") }
            }

            if let e = store.errorMessage {
                Section { Text(e).font(.footnote).foregroundStyle(Brand.red) }
            }
        }
        .scrollContentBackground(.hidden)
        .refreshable { await store.refresh() }
        .fullScreenCover(item: $recording, onDismiss: { Task { await store.refresh() } }) { target in
            RecordTakeView(target: target)
        }
    }
}

/// Todo el vocabulario, para grabar una palabra que no está en la lista propuesta.
struct WordPickerView: View {
    @Environment(ContractStore.self) private var contracts
    @Environment(ContributionStore.self) private var store
    @Environment(VocabularyCatalogStore.self) private var vocabulary
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    let pick: (String) -> Void

    private var labels: [String] {
        // Palabras del modelo + palabras aceptadas de la comunidad (las que más tomas necesitan).
        let ids = vocabulary.entries(modelLabels: contracts.labels.labels.map(\.id)).map(\.id)
        let q = query.trimmingCharacters(in: .whitespaces)
        return q.isEmpty ? ids : ids.filter { vocabulary.displayName($0).range(of: q, options: [.caseInsensitive, .diacriticInsensitive]) != nil }
    }

    var body: some View {
        List(labels, id: \.self) { label in
            Button {
                dismiss()
                pick(label)
            } label: {
                HStack {
                    Text(vocabulary.displayName(label)).foregroundStyle(Brand.white)
                    Spacer()
                    TakeDots(done: store.myTakes(label: label), needed: store.rules.minTakesPerLabel)
                }
            }
            .disabled(store.myTakes(label: label) >= store.rules.maxTakesPerLabel)
        }
        .searchable(text: $query, prompt: "Buscar palabra")
        .navigationTitle("Vocabulario")
        .scrollContentBackground(.hidden)
        .background(Brand.black)
    }
}
