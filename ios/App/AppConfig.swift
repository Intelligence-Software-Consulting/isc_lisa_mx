import Foundation
import UIKit

/// Valores de configuración que vienen del Info.plist (ver project.yml).
enum AppConfig {
    /// Raíz de la API de contribución.
    static var apiBaseURL: URL {
        let s = Bundle.main.object(forInfoDictionaryKey: "LisaAPIBaseURL") as? String ?? ""
        return URL(string: s).flatMap { $0.scheme == "https" ? $0 : nil } ?? URL(string: "https://lisa.iscit.com.mx")!
    }

    /// ID de cliente OAuth de Google para iOS. Vacío mientras no se configure en project.yml.
    static var googleClientID: String? {
        let s = (Bundle.main.object(forInfoDictionaryKey: "GIDClientID") as? String ?? "").trimmingCharacters(in: .whitespaces)
        return s.hasSuffix(".apps.googleusercontent.com") ? s : nil
    }

    /// Páginas legales publicadas en el sitio (las mismas que firma el registro web).
    static func legal(_ page: String) -> URL { apiBaseURL.appendingPathComponent("legal/\(page).html") }

    static var appVersion: String {
        let v = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?"
        let b = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "?"
        return "\(v) (\(b))"
    }

    /// Modelo del teléfono (p. ej. "iPhone16,1"), sin datos de la persona.
    static var deviceModel: String {
        var info = utsname()
        uname(&info)
        let id = withUnsafeBytes(of: &info.machine) { raw in
            String(decoding: raw.prefix { $0 != 0 }, as: UTF8.self)
        }
        return "\(id) iOS \(UIDevice.current.systemVersion)"
    }
}
