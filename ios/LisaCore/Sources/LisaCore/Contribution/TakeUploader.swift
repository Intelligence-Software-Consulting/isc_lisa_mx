import Foundation

/// Toma revisada por la persona y lista para subir. Se guarda en disco hasta que el servidor la confirme.
public struct PendingTake: Codable, Sendable, Equatable, Identifiable {
    public var id: UUID
    public var request: UploadRequest
    /// CSV de puntos (formato de la tesis). No hay video.
    public var keypointsFile: String
    public var createdAt: Date
    public var attempts: Int
    public var lastError: String?

    /// Texto corto para la lista de pendientes.
    public var title: String { request.label ?? request.suggestionId ?? "toma" }
}

public enum UploadOutcome: Equatable, Sendable {
    /// El servidor aceptó la toma.
    case accepted(CommitResult)
    /// Quedó en la cola para reintentar (sin red, sesión vencida…).
    case queued(String)
    /// El servidor la rechazó y no tiene caso reintentar; se borró del teléfono.
    case discarded(String)
}

/// Cola local de tomas pendientes, con subida en tres pasos:
/// `POST /api/app/uploads` → `PUT` del CSV de puntos a Blob (SAS de 15 min) → `POST …/commit`.
/// Nunca se sube video: la app no lo graba. El CSV se borra del teléfono en cuanto el servidor
/// confirma (o rechaza) la toma.
public actor TakeUploader {
    public let directory: URL
    private let client: ContributionClient
    private var queue: [PendingTake] = []
    private var processing = false
    private let fm = FileManager.default

    private var indexURL: URL { directory.appendingPathComponent("queue.json") }

    public init(directory: URL, client: ContributionClient) {
        self.directory = directory
        self.client = client
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: Self.protection)
        if let data = try? Data(contentsOf: directory.appendingPathComponent("queue.json")),
           let saved = try? JSONDecoder().decode([PendingTake].self, from: data) {
            queue = saved.filter { $0.keypointsFile.hasSuffix(".csv")
                && FileManager.default.fileExists(atPath: directory.appendingPathComponent($0.keypointsFile).path) }
        }
        // Versiones anteriores dejaban video (.mp4) y puntos en JSON en la cola: se borran sin subirse.
        let fm = FileManager.default
        for name in (try? fm.contentsOfDirectory(atPath: directory.path)) ?? []
        where name.hasSuffix(".mp4") || name.hasSuffix(".keypoints.json") {
            try? fm.removeItem(at: directory.appendingPathComponent(name))
        }
    }

    /// Protección de datos: las tomas pendientes solo se pueden leer con el teléfono desbloqueado.
    static var protection: [FileAttributeKey: Any]? {
        #if os(iOS)
        return [.protectionKey: FileProtectionType.complete]
        #else
        return nil
        #endif
    }

    public var pending: [PendingTake] { queue }

    /// Guarda el CSV de la toma en la cola y la registra. Devuelve su id.
    @discardableResult
    public func enqueue(_ request: UploadRequest, keypointsCSV: Data) throws -> UUID {
        let id = UUID()
        let pointsName = "\(id.uuidString).csv"
        let dest = directory.appendingPathComponent(pointsName)
        try keypointsCSV.write(to: dest, options: [.atomic])
        #if os(iOS)
        try? fm.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: dest.path)
        #endif
        queue.append(PendingTake(id: id, request: request, keypointsFile: pointsName,
                                 createdAt: Date(), attempts: 0, lastError: nil))
        save()
        return id
    }

    /// Sube una toma concreta (la que se acaba de grabar).
    public func upload(_ id: UUID) async -> UploadOutcome {
        while processing { try? await Task.sleep(nanoseconds: 200_000_000) }
        processing = true
        defer { processing = false }
        guard let take = queue.first(where: { $0.id == id }) else { return .discarded("La toma ya no está en el teléfono.") }
        return await process(take)
    }

    /// Reintenta todas las pendientes, una por una (en orden, para que el número de toma sea correcto).
    @discardableResult
    public func uploadAll() async -> [UUID: UploadOutcome] {
        guard !processing else { return [:] }
        processing = true
        defer { processing = false }
        var out: [UUID: UploadOutcome] = [:]
        for take in queue {
            let r = await process(take)
            out[take.id] = r
            // Sin red o sin sesión: no tiene caso seguir con las demás ahora.
            if case .queued = r { break }
        }
        return out
    }

    /// Borra una toma pendiente sin subirla.
    public func discard(_ id: UUID) {
        guard let t = queue.first(where: { $0.id == id }) else { return }
        remove(t)
    }

    /// Borra todas las pendientes (al cerrar sesión o retirar la participación).
    public func discardAll() {
        for t in queue { remove(t) }
    }

    private func process(_ take: PendingTake) async -> UploadOutcome {
        let points = directory.appendingPathComponent(take.keypointsFile)
        do {
            let ticket = try await client.startUpload(take.request)
            try await client.putBlob(points, to: ticket.keypointsUrl, contentType: "text/csv")
            var result = try await client.commit(uploadId: ticket.uploadId)
            result.uploadId = ticket.uploadId
            remove(take)
            return .accepted(result)
        } catch let e as ContributionError where e.isRetryable {
            update(take.id) { $0.attempts += 1; $0.lastError = e.errorDescription }
            return .queued(e.errorDescription ?? "Se reintentará.")
        } catch let e as ContributionError {
            // Consentimiento vencido o cuenta en revisión: se conserva hasta que se resuelva.
            if case .consentRequired = e { update(take.id) { $0.lastError = e.errorDescription }; return .queued(e.errorDescription ?? "") }
            if case .forbidden = e { update(take.id) { $0.lastError = e.errorDescription }; return .queued(e.errorDescription ?? "") }
            remove(take)
            return .discarded(e.errorDescription ?? "El servidor no aceptó la toma.")
        } catch {
            update(take.id) { $0.attempts += 1; $0.lastError = error.localizedDescription }
            return .queued("No se pudo enviar. Se reintentará.")
        }
    }

    private func update(_ id: UUID, _ change: (inout PendingTake) -> Void) {
        guard let i = queue.firstIndex(where: { $0.id == id }) else { return }
        change(&queue[i])
        save()
    }

    private func remove(_ take: PendingTake) {
        try? fm.removeItem(at: directory.appendingPathComponent(take.keypointsFile))
        queue.removeAll { $0.id == take.id }
        save()
    }

    private func save() {
        guard let data = try? JSONEncoder().encode(queue) else { return }
        try? data.write(to: indexURL, options: [.atomic])
    }
}
