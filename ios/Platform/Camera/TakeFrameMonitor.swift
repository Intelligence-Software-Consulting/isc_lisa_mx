@preconcurrency import AVFoundation
import Foundation

/// Acompaña una toma de contribución SIN grabar video: la app nunca escribe ni sube imágenes.
/// Solo mide, con los cuadros que llegan de la cámara, el tamaño de la imagen (para la proporción
/// alto/ancho que necesita el entrenamiento) y si el teléfono giró a media toma.
/// Los puntos de MediaPipe se juntan aparte, en `RecordTakeViewModel`.
///
/// `append` se llama en la cola de video; `start`/`finish` desde cualquier hilo.
final class TakeFrameMonitor: @unchecked Sendable {
    struct Result: Sendable {
        let width: Int
        let height: Int
        /// La imagen cambió de tamaño a media toma (se giró el teléfono).
        let rotated: Bool
        /// Cuadros que entregó la cámara (para diagnóstico; no se guardan).
        let cameraFrames: Int
    }

    private let lock = NSLock()
    private var active = false
    private var size: (Int, Int)?
    private var rotated = false
    private var frames = 0

    func start() {
        lock.lock(); defer { lock.unlock() }
        active = true; size = nil; rotated = false; frames = 0
    }

    func append(_ sampleBuffer: CMSampleBuffer) {
        guard let pb = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        let s = (CVPixelBufferGetWidth(pb), CVPixelBufferGetHeight(pb))
        lock.lock(); defer { lock.unlock() }
        guard active else { return }
        frames += 1
        if let size { if size != s { rotated = true } } else { size = s }
    }

    /// Termina la medición. `nil` si no llegó ningún cuadro.
    func finish() -> Result? {
        lock.lock(); defer { lock.unlock() }
        active = false
        guard let size else { return nil }
        return Result(width: size.0, height: size.1, rotated: rotated, cameraFrames: frames)
    }

    func cancel() {
        lock.lock(); defer { lock.unlock() }
        active = false
    }
}
