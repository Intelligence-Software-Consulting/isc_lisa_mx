import CoreMedia
import UIKit
import Foundation
import LisaCore
#if canImport(MediaPipeTasksVision)
import MediaPipeTasksVision
#endif

/// Extrae los 226 valores por cuadro con MediaPipe Tasks HolisticLandmarker (hito 4).
///
/// - La imagen llega ya rotada al horizonte y SIN espejo (contrato: mirror_model_input = false),
///   así que la orientación es `.up` y las manos conservan la etiqueta anatómica de MediaPipe.
/// - Modo `.video` con marcas de tiempo en milisegundos estrictamente crecientes.
/// - Los umbrales salen de `model_contract.landmarker.mobile_options`.
///
/// API verificada contra la interfaz Swift del SDK (MediaPipe Tasks 1.3.0/1.4.0): las opciones son un
/// `struct`, `NormalizedLandmark.visibility` es `Float?` y `MPImage(sampleBuffer:orientation:)` existe.
final class HolisticExtractor: FrameAnalyzer {
    enum SetupError: Error { case missingModel, unavailable }

    let minimumInterval: CFTimeInterval = 0 // todos los cuadros: la ventana es de 30 cuadros a 30 FPS
    /// MPImage(sampleBuffer:) solo acepta 32BGRA; con 420f lanzaba error y no llegaba ningún cuadro
    /// (la silueta nunca se activaba).
    let pixelFormat: OSType = kCVPixelFormatType_32BGRA
    private var lastTimestampMs = -1

    #if canImport(MediaPipeTasksVision)
    private let landmarker: HolisticLandmarker
    #endif

    static func modelPath(bundle: Bundle = .main) -> String? {
        bundle.path(forResource: "holistic_landmarker", ofType: "task")
    }

    init(modelPath: String, options mobile: [String: Double], runningMode: String = "video") throws {
        #if canImport(MediaPipeTasksVision)
        var o = HolisticLandmarkerOptions()
        o.baseOptions.modelAssetPath = modelPath
        o.runningMode = runningMode == "image" ? .image : .video
        o.minPoseDetectionConfidence = Float(mobile["minPoseDetectionConfidence"] ?? 0.85)
        o.minFaceDetectionConfidence = Float(mobile["minFaceDetectionConfidence"] ?? 0.85)
        o.minPosePresenceConfidence = Float(mobile["minPosePresenceConfidence"] ?? 0.25)
        o.minFacePresenceConfidence = Float(mobile["minFacePresenceConfidence"] ?? 0.25)
        o.minHandLandmarksConfidence = Float(mobile["minHandLandmarksConfidence"] ?? 0.25)
        o.outputFaceBlendshapes = false
        o.outputPoseSegmentationMasks = false
        landmarker = try HolisticLandmarker(options: o)
        #else
        throw SetupError.unavailable
        #endif
    }

    func analyze(_ sampleBuffer: CMSampleBuffer, timestamp: TimeInterval) -> FrameAnalysis? {
        guard let pb = CMSampleBufferGetImageBuffer(sampleBuffer) else { return nil }
        let isLandscape = CVPixelBufferGetWidth(pb) > CVPixelBufferGetHeight(pb)
        let luma = VisionFramingDetector.meanLuma(pb)
        #if canImport(MediaPipeTasksVision)
        guard let image = try? MPImage(sampleBuffer: sampleBuffer, orientation: .up) else { return nil }
        return analyze(image: image, timestamp: timestamp, isLandscape: isLandscape, luma: luma)
        #else
        return nil
        #endif
    }

    /// Para el modo de paridad: cuadros de un archivo de video.
    /// `orientation` corrige los videos grabados con el teléfono, que guardan los cuadros sin rotar
    /// y la rotación aparte (`preferredTransform`).
    func analyze(pixelBuffer pb: CVPixelBuffer, timestamp: TimeInterval,
                 orientation: UIImage.Orientation = .up) -> FrameAnalysis? {
        #if canImport(MediaPipeTasksVision)
        guard let image = try? MPImage(pixelBuffer: pb, orientation: orientation) else { return nil }
        let rawLandscape = CVPixelBufferGetWidth(pb) > CVPixelBufferGetHeight(pb)
        let rotated = [.left, .right, .leftMirrored, .rightMirrored].contains(orientation)
        return analyze(image: image, timestamp: timestamp, isLandscape: rotated ? !rawLandscape : rawLandscape, luma: nil)
        #else
        return nil
        #endif
    }

    #if canImport(MediaPipeTasksVision)
    /// Confianza del punto para la guía de encuadre. Si el SDK no trae `visibility`,
    /// usa `presence`; si tampoco, 1 cuando el punto cae dentro de la imagen.
    static func confidence(_ l: NormalizedLandmark) -> Float {
        if let v = l.visibility { return v }
        if let p = l.presence { return p }
        return (0...1).contains(l.x) && (0...1).contains(l.y) ? 1 : 0
    }

    private func analyze(image: MPImage, timestamp: TimeInterval, isLandscape: Bool, luma: Double?) -> FrameAnalysis? {
        var ms = Int((timestamp * 1000).rounded())
        if ms <= lastTimestampMs { ms = lastTimestampMs + 1 } // MediaPipe exige tiempos crecientes
        lastTimestampMs = ms
        guard let r = try? landmarker.detect(videoFrame: image, timestampInMilliseconds: ms) else { return nil }

        let pose: [PoseLandmark]? = r.poseLandmarks.isEmpty ? nil : r.poseLandmarks.map {
            PoseLandmark(x: $0.x, y: $0.y, z: $0.z, visibility: Self.confidence($0))
        }
        func hand(_ lms: [NormalizedLandmark]) -> [Landmark3D]? {
            lms.isEmpty ? nil : lms.map { Landmark3D(x: $0.x, y: $0.y, z: $0.z) }
        }
        guard let converted = try? HolisticConversion.convert(
            pose: pose, leftHand: hand(r.leftHandLandmarks), rightHand: hand(r.rightHandLandmarks),
            timestamp: timestamp, isLandscape: isLandscape, meanLuma: luma) else { return nil }
        return FrameAnalysis(observation: converted.observation, keypoints: converted.frame)
    }
    #endif
}
