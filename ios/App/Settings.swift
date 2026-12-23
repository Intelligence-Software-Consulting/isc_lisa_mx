import SwiftUI

/// Claves de preferencias locales. La única cuenta es la opcional de «Contribuir» (Google o Apple).
enum SettingsKey {
    static let onboardingDone = "onboardingDone"
    static let mirrorPreview = "mirrorPreview"
    static let showSilhouette = "showSilhouette"
    static let manualMode = "manualMode"
    static let haptics = "haptics"
    static let speech = "speech"
    /// "back" (modo intérprete, predeterminado) o "front" (práctica).
    static let cameraPosition = "cameraPosition"
    static let showDiagnostics = "showDiagnostics"
    /// Modelo de reconocimiento: "v2norm" (predeterminado desde el 17-dic) o "v46" (original del contrato).
    /// Clave nueva para que todos arranquen con v2 aunque antes hubieran guardado v46.
    static let recognitionModel = "recognitionModel.v2default"
    /// Al terminar una frase en Reconocer, pedir que se marque cada palabra (✓/✗). Predeterminado: sí.
    static let askFeedback = "askFeedback"
}

/// Interruptores de funciones aún no habilitadas.
/// Modelos que la app puede empaquetar en ios/App/Model.
enum RecognitionModelChoice: String, CaseIterable, Identifiable {
    case v46, v2norm
    var id: String { rawValue }
    var weightsName: String { self == .v46 ? "lstm_64_128_v46.weights" : "lstm_64_128_v2norm.weights" }
    /// `model_id` del manifiesto empaquetado (cambia con cada modelo que publica el pipeline on-premise).
    func bundledModelId(bundle: Bundle = .main) -> String? {
        guard let url = bundle.url(forResource: weightsName, withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        return obj["model_id"] as? String
    }
    /// Predeterminado: v2 tolera distancia, orientación y personas distintas (17-dic-2026).
    static let defaultChoice: RecognitionModelChoice = .v2norm
    var title: String { self == .v46 ? "v46 · original (solo horizontal)" : "v2 · recomendado" }
    /// v46 usa coordenadas de imagen sin normalizar: en vertical sus números no se parecen al entrenamiento.
    var requiresLandscape: Bool { self == .v46 }
    var detail: String {
        self == .v46 ? "LSTM 64-128 v46 (contrato)"
                     : "LSTM 64-128 re-entrenado con normalización corporal (experimental)"
    }
}

enum FeatureFlags {
    /// «Apoya el desarrollo»: apoyos voluntarios con StoreKit (`TipStore`). Los productos se dan de alta en
    /// App Store Connect; mientras no existan, la pantalla avisa que no están disponibles.
    static let supportTips = true
    /// Botón "Escuchar" (voz del resultado). Oculto por decisión del usuario (15-dic): no es prioritario
    /// y no funcionaba bien. El código se conserva; poner en `true` para reactivarlo.
    static let speech = false
    /// «Contribuir con mis señas»: signantes registrados graban y suben tomas del vocabulario
    /// y proponen palabras (API en lisa.iscit.com.mx). Google necesita GOOGLE_IOS_CLIENT_ID en project.yml.
    static let contribute = true
}
