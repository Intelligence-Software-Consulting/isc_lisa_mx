import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Errores de la API de contribución con el mensaje que conviene mostrar.
public enum ContributionError: Error, Equatable, LocalizedError, Sendable {
    /// 401: falta sesión o expiró. Hay que volver a entrar.
    case unauthorized(String)
    /// 428: cambió la versión del consentimiento.
    case consentRequired(String)
    /// 403: cuenta en revisión o registro solo de apoyo.
    case forbidden(String)
    /// 400/404/409…: la solicitud no se puede repetir tal cual.
    case rejected(status: Int, message: String)
    /// 5xx, sin red o tiempo agotado: se puede reintentar.
    case transient(String)
    case invalidResponse

    public var errorDescription: String? {
        switch self {
        case .unauthorized(let m), .consentRequired(let m), .forbidden(let m), .transient(let m): return m
        case .rejected(_, let m): return m
        case .invalidResponse: return "Respuesta inesperada del servidor. Intenta más tarde."
        }
    }

    /// Vale la pena reintentar más tarde sin cambiar nada.
    public var isRetryable: Bool {
        switch self {
        case .transient, .unauthorized: return true
        default: return false
        }
    }
}

/// Transporte HTTP inyectable (URLSession en la app, falso en las pruebas).
public protocol HTTPTransport: Sendable {
    func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse)
    func upload(_ request: URLRequest, fromFile file: URL) async throws -> (Data, HTTPURLResponse)
}

public struct URLSessionTransport: HTTPTransport {
    let session: URLSession
    public init(session: URLSession = .shared) { self.session = session }

    public func send(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        try await withCheckedThrowingContinuation { cont in
            session.dataTask(with: request) { data, response, error in
                if let error { return cont.resume(throwing: error) }
                guard let http = response as? HTTPURLResponse else { return cont.resume(throwing: ContributionError.invalidResponse) }
                cont.resume(returning: (data ?? Data(), http))
            }.resume()
        }
    }

    public func upload(_ request: URLRequest, fromFile file: URL) async throws -> (Data, HTTPURLResponse) {
        try await withCheckedThrowingContinuation { cont in
            session.uploadTask(with: request, fromFile: file) { data, response, error in
                if let error { return cont.resume(throwing: error) }
                guard let http = response as? HTTPURLResponse else { return cont.resume(throwing: ContributionError.invalidResponse) }
                cont.resume(returning: (data ?? Data(), http))
            }.resume()
        }
    }
}

/// Cliente de `web/api` para la app. Manda el ID token de Google o Apple en `X-Lisa-Id-Token`
/// (Static Web Apps reserva `Authorization`).
public final class ContributionClient: Sendable {
    public typealias TokenProvider = @Sendable () async throws -> String

    public let baseURL: URL
    let transport: HTTPTransport
    let token: TokenProvider

    public init(baseURL: URL, transport: HTTPTransport = URLSessionTransport(), token: @escaping TokenProvider) {
        self.baseURL = baseURL; self.transport = transport; self.token = token
    }

    // MARK: Endpoints (contracts/contribution_contract.v1.json -> endpoints)

    public func session() async throws -> AppSession { try await call("GET", "api/app/session") }

    public func register(_ body: RegistrationBody) async throws -> RegistrationResult {
        try await call("POST", "api/app/register", body: body)
    }

    public func assignments(limit: Int = 10) async throws -> AssignmentsResponse {
        try await call("GET", "api/app/assignments", query: ["limit": String(limit)])
    }

    public func startUpload(_ r: UploadRequest) async throws -> UploadTicket { try await call("POST", "api/app/uploads", body: r) }

    public func commit(uploadId: String) async throws -> CommitResult {
        try await call("POST", "api/app/uploads/\(Self.pathSafe(uploadId))/commit", body: [String: String]())
    }

    public func clips() async throws -> [ContributedClip] {
        let r: ClipsResponse = try await call("GET", "api/app/clips")
        return r.clips
    }

    public func deleteClip(id: String) async throws {
        let _: [String: Bool] = try await call("DELETE", "api/app/clips/\(Self.pathSafe(id))")
    }

    public func suggestions() async throws -> [WordSuggestion] {
        let r: SuggestionsResponse = try await call("GET", "api/app/suggestions")
        return r.suggestions
    }

    public func suggest(word: String, meaning: String, region: String) async throws -> SuggestionCreated {
        try await call("POST", "api/app/suggestions", body: ["word": word, "meaning": meaning, "region": region])
    }

    /// Retira la participación: borra clips, conteo y registro.
    public func revoke() async throws {
        let _: [String: Bool] = try await call("DELETE", "api/app/me")
    }

    /// Avance público agregado (no necesita sesión).
    public func progress() async throws -> VocabularyProgress {
        try await call("GET", "api/vocabulary/progress", authenticated: false)
    }

    /// Catálogo público del vocabulario: base + palabras de la comunidad aceptadas (no necesita sesión).
    public func catalog() async throws -> VocabularyCatalog {
        try await call("GET", "api/vocabulary/catalog", authenticated: false)
    }

    /// Sube un archivo a la URL SAS de Blob Storage que dio `startUpload` (válida 15 min).
    public func putBlob(_ file: URL, to url: String, contentType: String) async throws {
        guard let u = URL(string: url), u.scheme == "https" else { throw ContributionError.invalidResponse }
        var r = URLRequest(url: u, timeoutInterval: 120)
        r.httpMethod = "PUT"
        r.setValue("BlockBlob", forHTTPHeaderField: "x-ms-blob-type")
        r.setValue(contentType, forHTTPHeaderField: "Content-Type")
        let (_, http): (Data, HTTPURLResponse)
        do { (_, http) = try await transport.upload(r, fromFile: file) }
        catch let e as ContributionError { throw e }
        catch { throw ContributionError.transient("Sin conexión. La toma se enviará cuando vuelva la red.") }
        guard (200..<300).contains(http.statusCode) else {
            // 403 = SAS vencido; se pide uno nuevo en el siguiente intento.
            throw ContributionError.transient("No se pudo subir la toma (\(http.statusCode)). Se reintentará.")
        }
    }

    // MARK: HTTP

    static func pathSafe(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(CharacterSet(charactersIn: "-_"))) ?? s
    }

    func makeRequest(_ method: String, _ path: String, query: [String: String] = [:], body: Data?, idToken: String?) -> URLRequest {
        var comps = URLComponents(url: baseURL.appendingPathComponent(path), resolvingAgainstBaseURL: false)!
        if !query.isEmpty { comps.queryItems = query.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) } }
        var r = URLRequest(url: comps.url!, timeoutInterval: 30)
        r.httpMethod = method
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        if let idToken { r.setValue(idToken, forHTTPHeaderField: "X-Lisa-Id-Token") }
        if let body {
            r.httpBody = body
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        return r
    }

    func call<T: Decodable>(_ method: String, _ path: String, query: [String: String] = [:],
                            authenticated: Bool = true) async throws -> T {
        try await call(method, path, query: query, bodyData: nil, authenticated: authenticated)
    }

    func call<T: Decodable, B: Encodable>(_ method: String, _ path: String, query: [String: String] = [:],
                                          body: B, authenticated: Bool = true) async throws -> T {
        try await call(method, path, query: query, bodyData: try JSONEncoder().encode(body), authenticated: authenticated)
    }

    private func call<T: Decodable>(_ method: String, _ path: String, query: [String: String],
                                    bodyData: Data?, authenticated: Bool) async throws -> T {
        let idToken = authenticated ? try await token() : nil
        let request = makeRequest(method, path, query: query, body: bodyData, idToken: idToken)
        let data: Data, http: HTTPURLResponse
        do { (data, http) = try await transport.send(request) }
        catch let e as ContributionError { throw e }
        catch { throw ContributionError.transient("Sin conexión. Revisa tu red e intenta de nuevo.") }
        try Self.check(data: data, response: http)
        do { return try JSONDecoder().decode(T.self, from: data) }
        catch { throw ContributionError.invalidResponse }
    }

    /// Traduce el estado HTTP. El sitio redirige los 401 a /registro.html (responseOverrides);
    /// si llega HTML en lugar de JSON también es falta de sesión.
    static func check(data: Data, response: HTTPURLResponse) throws {
        let type = (response.value(forHTTPHeaderField: "Content-Type") ?? "").lowercased()
        if type.contains("text/html") || response.url?.path.hasSuffix("registro.html") == true {
            throw ContributionError.unauthorized("Tu sesión expiró. Vuelve a entrar.")
        }
        let status = response.statusCode
        guard !(200..<300).contains(status) else { return }
        let message = (try? JSONDecoder().decode([String: String].self, from: data))?["error"]
        switch status {
        case 401: throw ContributionError.unauthorized(message ?? "Inicia sesión para continuar.")
        case 428: throw ContributionError.consentRequired(message ?? "Revisa y acepta la nueva versión del consentimiento.")
        case 403: throw ContributionError.forbidden(message ?? "Tu cuenta todavía no puede grabar.")
        case 408, 429, 500...: throw ContributionError.transient(message ?? "El servidor no respondió. Intenta más tarde.")
        default: throw ContributionError.rejected(status: status, message: message ?? "No se pudo completar (\(status)).")
        }
    }
}
