import Foundation
import LisaCore

/// Qué detector y qué motor usa la pantalla Reconocer.
/// Real: MediaPipe Holistic (226 valores) + LSTM 64-128 v46 nativa.
/// Simulado: Apple Vision solo para encuadre + motor de demostración, siempre marcado en pantalla.
struct RecognitionBackend {
    let analyzer: FrameAnalyzer
    let engine: any InferenceEngine
    let isReal: Bool
    /// Por qué no es real (para Configuración y Acerca de).
    let simulatedReason: String?

    static func make(contracts: ContractStore, choice: RecognitionModelChoice = .defaultChoice,
                     bundle: Bundle = .main) -> RecognitionBackend {
        var reasons: [String] = []
        var engine: (any InferenceEngine)?
        let weightsName = choice.weightsName
        if let bin = bundle.url(forResource: weightsName, withExtension: "bin"),
           let json = bundle.url(forResource: weightsName, withExtension: "json") {
            do {
                // v46 se verifica contra el SHA del contrato; el experimental, por su preprocesamiento declarado.
                let w = try LSTMWeights(manifestData: Data(contentsOf: json), weightsData: Data(contentsOf: bin),
                                        expectedSourceSha256: choice == .v46 ? contracts.model.model.sha256 : nil)
                if choice == .v2norm && w.manifest.preprocessing != "window_norm_v2" {
                    throw CocoaError(.fileReadCorruptFile)
                }
                engine = NativeLSTMEngine(weights: w)
            } catch {
                reasons.append("Los pesos empaquetados no coinciden con el contrato (\(error)).")
            }
        } else {
            reasons.append("Faltan los pesos \(weightsName) en ios/App/Model.")
        }

        var extractor: HolisticExtractor?
        if let path = HolisticExtractor.modelPath(bundle: bundle) {
            do { extractor = try HolisticExtractor(modelPath: path, options: contracts.model.landmarker.mobileOptions) }
            catch { reasons.append("No se pudo iniciar MediaPipe Holistic (\(error)).") }
        } else {
            reasons.append("Falta holistic_landmarker.task en ios/App/Model.")
        }

        if let engine, let extractor {
            return RecognitionBackend(analyzer: extractor, engine: engine, isReal: true, simulatedReason: nil)
        }
        return RecognitionBackend(analyzer: VisionFramingDetector(),
                                  engine: SimulatedInferenceEngine(classCount: contracts.labels.count),
                                  isReal: false, simulatedReason: reasons.joined(separator: " "))
    }

    /// Diagnóstico barato (sin crear MediaPipe) para Configuración y Acerca de.
    static func status(choice: RecognitionModelChoice = .defaultChoice, bundle: Bundle = .main) -> (isReal: Bool, detail: String) {
        let hasWeights = bundle.url(forResource: choice.weightsName, withExtension: "bin") != nil
        let hasHolistic = HolisticExtractor.modelPath(bundle: bundle) != nil
        switch (hasWeights, hasHolistic) {
        case (true, true): return (true, "Real: MediaPipe Holistic + \(choice.detail) en el dispositivo")
        case (false, _): return (false, "Simulado: faltan los pesos del modelo")
        case (_, false): return (false, "Simulado: falta el modelo de MediaPipe")
        }
    }
}
