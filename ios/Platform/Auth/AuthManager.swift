import AuthenticationServices
import Foundation
import Observation
import UIKit
#if canImport(GoogleSignIn)
import GoogleSignIn
#endif

/// Sesión para contribuir. La app no tiene contraseñas propias: usa el ID token de Google
/// (la misma cuenta que el registro en lisa.iscit.com.mx) o de Sign in with Apple, y lo manda
/// a la API en `X-Lisa-Id-Token`. La API enlaza la cuenta de Google por correo verificado.
@MainActor
@Observable
final class AuthManager {
    enum Provider: String { case google, apple }

    enum AuthFailure: LocalizedError {
        case notConfigured, noWindow, noToken, reauthRequired
        var errorDescription: String? {
            switch self {
            case .notConfigured: return "El inicio con Google aún no está configurado en esta versión."
            case .noWindow: return "No se pudo abrir la ventana de inicio de sesión."
            case .noToken: return "No recibimos la confirmación de tu cuenta. Intenta de nuevo."
            case .reauthRequired: return "Confirma tu cuenta para continuar."
            }
        }
    }

    private(set) var provider: Provider?
    /// Nombre para precargar el registro (Google o Apple, solo si la persona lo compartió).
    private(set) var displayName: String?
    private(set) var email: String?
    private(set) var isRestoring = true
    /// La API rechazó el token o el de Apple venció: hay que volver a entrar.
    var needsReauth = false

    private var appleToken: (value: String, expires: Date)?

    var isSignedIn: Bool { provider != nil }
    var googleAvailable: Bool { AppConfig.googleClientID != nil }

    private enum Key {
        static let provider = "provider", appleUser = "appleUser", name = "displayName", email = "email"
    }

    init() {
        #if canImport(GoogleSignIn)
        if let id = AppConfig.googleClientID { GIDSignIn.sharedInstance.configuration = GIDConfiguration(clientID: id) }
        #endif
    }

    // MARK: Restaurar

    func restore() async {
        defer { isRestoring = false }
        guard let saved = Keychain.get(Key.provider).flatMap(Provider.init(rawValue:)) else { return }
        displayName = Keychain.get(Key.name)
        email = Keychain.get(Key.email)
        switch saved {
        case .google:
            #if canImport(GoogleSignIn)
            guard googleAvailable, GIDSignIn.sharedInstance.hasPreviousSignIn() else { return clear() }
            do {
                let user: GIDGoogleUser = try await withCheckedThrowingContinuation { cont in
                    GIDSignIn.sharedInstance.restorePreviousSignIn { user, error in
                        if let user { cont.resume(returning: user) } else { cont.resume(throwing: error ?? AuthFailure.noToken) }
                    }
                }
                adoptGoogle(user)
            } catch {
                clear()
            }
            #else
            clear()
            #endif
        case .apple:
            guard let user = Keychain.get(Key.appleUser) else { return clear() }
            let state = try? await ASAuthorizationAppleIDProvider().credentialState(forUserID: user)
            if state == .authorized {
                provider = .apple // el token de Apple dura 10 min: se pide de nuevo al usarlo
            } else {
                clear()
            }
        }
    }

    // MARK: Google

    func signInWithGoogle() async throws {
        #if canImport(GoogleSignIn)
        guard googleAvailable else { throw AuthFailure.notConfigured }
        guard let presenter = Self.topViewController() else { throw AuthFailure.noWindow }
        let user: GIDGoogleUser = try await withCheckedThrowingContinuation { cont in
            GIDSignIn.sharedInstance.signIn(withPresenting: presenter) { result, error in
                if let user = result?.user { cont.resume(returning: user) } else { cont.resume(throwing: error ?? AuthFailure.noToken) }
            }
        }
        adoptGoogle(user)
        #else
        throw AuthFailure.notConfigured
        #endif
    }

    #if canImport(GoogleSignIn)
    private func adoptGoogle(_ user: GIDGoogleUser) {
        provider = .google
        needsReauth = false
        displayName = user.profile?.name
        email = user.profile?.email
        Keychain.set(Provider.google.rawValue, for: Key.provider)
        Keychain.set(displayName, for: Key.name)
        Keychain.set(email, for: Key.email)
    }
    #endif

    // MARK: Apple

    func configureAppleRequest(_ request: ASAuthorizationAppleIDRequest) {
        request.requestedScopes = [.fullName, .email]
    }

    func handleApple(_ result: Result<ASAuthorization, Error>) throws {
        let auth = try result.get()
        guard let cred = auth.credential as? ASAuthorizationAppleIDCredential,
              let data = cred.identityToken, let token = String(data: data, encoding: .utf8) else {
            throw AuthFailure.noToken
        }
        appleToken = (token, Self.expiry(of: token) ?? Date().addingTimeInterval(540))
        provider = .apple
        needsReauth = false
        Keychain.set(Provider.apple.rawValue, for: Key.provider)
        Keychain.set(cred.user, for: Key.appleUser)
        // Apple solo manda nombre y correo la primera vez: se guardan para precargar el registro.
        if let n = cred.fullName, let name = PersonNameComponentsFormatter().string(from: n).nilIfEmpty {
            displayName = name
            Keychain.set(name, for: Key.name)
        }
        if let e = cred.email {
            email = e
            Keychain.set(e, for: Key.email)
        }
    }

    // MARK: Token para la API

    /// ID token vigente. Google lo renueva solo; el de Apple dura 10 minutos y, si venció,
    /// pide a la persona confirmar de nuevo con Apple (`needsReauth`).
    func idToken() async throws -> String {
        switch provider {
        case .google:
            #if canImport(GoogleSignIn)
            guard let current = GIDSignIn.sharedInstance.currentUser else { needsReauth = true; throw AuthFailure.reauthRequired }
            let user: GIDGoogleUser = try await withCheckedThrowingContinuation { cont in
                current.refreshTokensIfNeeded { user, error in
                    if let user { cont.resume(returning: user) } else { cont.resume(throwing: error ?? AuthFailure.noToken) }
                }
            }
            guard let t = user.idToken?.tokenString else { throw AuthFailure.noToken }
            return t
            #else
            throw AuthFailure.notConfigured
            #endif
        case .apple:
            if let t = appleToken, t.expires.timeIntervalSinceNow > 30 { return t.value }
            needsReauth = true
            throw AuthFailure.reauthRequired
        case nil:
            needsReauth = true
            throw AuthFailure.reauthRequired
        }
    }

    func signOut() {
        #if canImport(GoogleSignIn)
        GIDSignIn.sharedInstance.signOut()
        #endif
        clear()
    }

    /// Al eliminar la cuenta: además de cerrar sesión, retira el permiso que la persona dio a LISA Mx en Google.
    func disconnect() async {
        #if canImport(GoogleSignIn)
        if provider == .google {
            await withCheckedContinuation { cont in
                GIDSignIn.sharedInstance.disconnect { _ in cont.resume() } // sin red, basta con cerrar sesión
            }
        }
        #endif
        signOut()
    }

    private func clear() {
        provider = nil; displayName = nil; email = nil; appleToken = nil
        for k in [Key.provider, Key.appleUser, Key.name, Key.email] { Keychain.set(nil, for: k) }
    }

    /// Para `onOpenURL`: Google regresa a la app por su esquema de URL.
    static func handle(url: URL) -> Bool {
        #if canImport(GoogleSignIn)
        return GIDSignIn.sharedInstance.handle(url)
        #else
        return false
        #endif
    }

    // MARK: Utilidades

    /// `exp` del JWT (sin verificar la firma: eso lo hace el servidor).
    static func expiry(of jwt: String) -> Date? {
        let parts = jwt.split(separator: ".")
        guard parts.count >= 2 else { return nil }
        var b64 = String(parts[1]).replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        while b64.count % 4 != 0 { b64 += "=" }
        guard let data = Data(base64Encoded: b64),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let exp = obj["exp"] as? Double else { return nil }
        return Date(timeIntervalSince1970: exp)
    }

    static func topViewController() -> UIViewController? {
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive } ?? UIApplication.shared.connectedScenes.first as? UIWindowScene
        var top = scene?.keyWindow?.rootViewController
        while let next = top?.presentedViewController { top = next }
        return top
    }
}

extension String {
    var nilIfEmpty: String? { trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : self }
}
