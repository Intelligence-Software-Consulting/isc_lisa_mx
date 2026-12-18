import CoreMedia
import CoreVideo
import LisaCore

/// Resultado de analizar un cuadro de cámara.
struct FrameAnalysis: Sendable {
    /// Para la guía de encuadre.
    let observation: BodyObservation
    /// Los 226 valores del modelo; `nil` si el analizador solo sirve para encuadre (Vision).
    let keypoints: KeypointFrame?
}

/// Cualquier detector que la cámara pueda usar. Se llama en la cola de video, nunca en la principal.
protocol FrameAnalyzer: AnyObject {
    /// Intervalo mínimo entre análisis. MediaPipe analiza todos los cuadros (30 FPS del contrato);
    /// Vision solo guía el encuadre y basta con ~15 Hz.
    var minimumInterval: CFTimeInterval { get }
    /// Formato de píxel que la cámara debe entregar. MediaPipe solo acepta 32BGRA
    /// (MPImage rechaza NV12/420f); Vision acepta ambos.
    var pixelFormat: OSType { get }
    func analyze(_ sampleBuffer: CMSampleBuffer, timestamp: TimeInterval) -> FrameAnalysis?
}

extension FrameAnalyzer {
    var pixelFormat: OSType { kCVPixelFormatType_420YpCbCr8BiPlanarFullRange }
}
