import Foundation
import Observation
import LisaCore

/// Estado de la contribución del signante: sesión, registro, palabras, clips y cola de subida.
@MainActor
@Observable
final class ContributionStore {
    let auth: AuthManager
    let client: ContributionClient
    let uploader: TakeUploader

    private(set) var session: AppSession?
    private(set) var assignments: [Assignment] = []
    private(set) var clips: [ContributedClip] = []
    private(set) var suggestions: [WordSuggestion] = []
    private(set) var pending: [PendingTake] = []
    private(set) var isLoading = false
    var errorMessage: String?
    /// Confirmación tras eliminar la cuenta; se muestra en la pantalla de entrar.
    private(set) var deletedNotice: String?

    var rules: ContributionRules { session?.rules ?? .v1 }
    var status: ContributorStatus? { session.map { ContributorStatus($0.contributor, rules: $0.rules) } }
    var summary: ContributionSummary { ContributionSummary(clips: clips, minTakes: rules.minTakesPerLabel) }

    init(auth: AuthManager) {
        self.auth = auth
        let client = ContributionClient(baseURL: AppConfig.apiBaseURL) { [weak auth] in
            guard let auth else { throw AuthManager.AuthFailure.reauthRequired }
            return try await auth.idToken()
        }
        self.client = client
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("ContribucionesPendientes", isDirectory: true)
        self.uploader = TakeUploader(directory: dir, client: client)
    }

    // MARK: Carga

    /// Sesión y, si la persona ya puede grabar, sus palabras, clips y propuestas.
    func refresh() async {
        guard auth.isSignedIn else { return }
        deletedNotice = nil
        isLoading = true
        defer { isLoading = false }
        do {
            session = try await client.session()
            errorMessage = nil
            if status == .active {
                async let a = client.assignments(limit: 12)
                async let c = client.clips()
                async let s = client.suggestions()
                assignments = try await a.assignments
                clips = try await c
                suggestions = (try? await s) ?? []
                await retryPending()
            }
        } catch {
            handle(error)
        }
        pending = await uploader.pending
    }

    func register(_ form: RegistrationForm) async -> Bool {
        do {
            _ = try await client.register(form.body(consentVersion: rules.consentVersion))
            await refresh()
            return true
        } catch {
            handle(error)
            return false
        }
    }

    // MARK: Tomas

    func myTakes(label: String) -> Int { summary.takesByLabel[label] ?? 0 }
    func myTakes(suggestion id: String) -> Int { summary.takesBySuggestion[id] ?? 0 }

    /// Encola la toma revisada y la sube. El resultado del servidor actualiza los conteos.
    /// Envía una toma: solo su CSV de puntos (nunca video).
    func submit(_ request: UploadRequest, keypointsCSV: Data) async -> UploadOutcome {
        let id: UUID
        do { id = try await uploader.enqueue(request, keypointsCSV: keypointsCSV) }
        catch { return .discarded("No se pudo guardar la toma en el teléfono.") }
        let outcome = await uploader.upload(id)
        if case .accepted(let r) = outcome {
            // Se refleja de inmediato; la lista completa se vuelve a leer al regresar.
            clips.append(ContributedClip(id: r.uploadId ?? id.uuidString, kind: request.kind, label: request.label,
                                         suggestionId: request.suggestionId, take: r.take, createdAt: nil))
        }
        pending = await uploader.pending
        return outcome
    }

    func retryPending() async {
        let results = await uploader.uploadAll()
        if results.values.contains(where: { if case .accepted = $0 { return true } else { return false } }) {
            clips = (try? await client.clips()) ?? clips
        }
        pending = await uploader.pending
    }

    func discardPending(_ id: UUID) async {
        await uploader.discard(id)
        pending = await uploader.pending
    }

    func deleteClip(_ clip: ContributedClip) async {
        do {
            try await client.deleteClip(id: clip.id)
            clips.removeAll { $0.id == clip.id }
        } catch { handle(error) }
    }

    // MARK: Propuestas

    func suggest(word: String, meaning: String, region: String) async throws -> SuggestionCreated {
        let r = try await client.suggest(word: word, meaning: meaning, region: region)
        suggestions.insert(WordSuggestion(id: r.suggestionId, word: word, status: "pending_takes", createdAt: nil), at: 0)
        return r
    }

    // MARK: Cuenta

    /// Elimina la cuenta: el servidor borra clips, conteo y registro; en el teléfono se borran las tomas pendientes
    /// y la sesión. Google se desvincula solo; con Apple la persona lo hace en Ajustes (TN3194, sin token guardado).
    func revoke() async -> Bool {
        do {
            try await client.revoke()
            await uploader.discardAll()
            let usedApple = auth.provider == .apple
            await auth.disconnect()
            reset()
            errorMessage = nil
            deletedNotice = usedApple
                ? "Eliminamos tu cuenta y tus tomas. Para desvincular también tu cuenta de Apple, abre Ajustes › tu nombre › Iniciar sesión con Apple › LISA Mx y toca Dejar de usar."
                : "Eliminamos tu cuenta y tus tomas."
            return true
        } catch {
            handle(error)
            return false
        }
    }

    func signOut() async {
        await uploader.discardAll()
        auth.signOut()
        reset()
    }

    private func reset() {
        session = nil; assignments = []; clips = []; suggestions = []; pending = []
    }

    func handle(_ error: Error) {
        if case ContributionError.unauthorized = error { auth.needsReauth = true }
        if case AuthManager.AuthFailure.reauthRequired = error { auth.needsReauth = true; return }
        errorMessage = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
    }
}
