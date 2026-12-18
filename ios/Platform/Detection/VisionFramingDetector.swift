import Vision
import CoreMedia
import CoreVideo
import QuartzCore
import LisaCore

/// Detector PROVISIONAL de encuadre con Apple Vision (hito 3).
/// Solo alimenta la guía (nariz, hombros, conteo de manos, luz). Los 226 valores del modelo
/// saldrán de MediaPipe Holistic en el hito 4; Vision no tiene paridad con MediaPipe y no se usa para inferir.
final class VisionFramingDetector: FrameAnalyzer {
    let minimumInterval: CFTimeInterval = 1.0 / 15.0

    private let bodyRequest = VNDetectHumanBodyPoseRequest()
    private let handRequest: VNDetectHumanHandPoseRequest = {
        let r = VNDetectHumanHandPoseRequest()
        r.maximumHandCount = 2
        return r
    }()
    /// SUPOSICIÓN: confianza mínima para contar una mano; calibrar en dispositivo.
    private let minHandConfidence: Float = 0.5

    func analyze(_ sampleBuffer: CMSampleBuffer, timestamp: TimeInterval) -> FrameAnalysis? {
        observe(sampleBuffer, timestamp: timestamp).map { FrameAnalysis(observation: $0, keypoints: nil) }
    }

    func observe(_ sampleBuffer: CMSampleBuffer, timestamp: TimeInterval) -> BodyObservation? {
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return nil }
        let width = CVPixelBufferGetWidth(pixelBuffer), height = CVPixelBufferGetHeight(pixelBuffer)

        // El búfer ya viene rotado al horizonte y sin espejo, así que la orientación es .up.
        let handler = VNImageRequestHandler(cvPixelBuffer: pixelBuffer, orientation: .up, options: [:])
        do {
            try handler.perform([bodyRequest, handRequest])
        } catch {
            return nil
        }

        var obs = BodyObservation(timestamp: timestamp, isLandscape: width > height)
        obs.meanLuma = Self.meanLuma(pixelBuffer)

        if let body = bodyRequest.results?.max(by: { $0.confidence < $1.confidence }),
           let points = try? body.recognizedPoints(.all) {
            // Vision usa origen abajo a la izquierda; el contrato usa arriba a la izquierda.
            // `LisaCore.Joint` va calificado: desde el SDK de iOS 18, Vision también define `Joint`.
            func joint(_ name: VNHumanBodyPoseObservation.JointName) -> LisaCore.Joint? {
                guard let p = points[name], p.confidence > 0 else { return nil }
                return LisaCore.Joint(x: Double(p.location.x), y: 1 - Double(p.location.y), confidence: Double(p.confidence))
            }
            obs.nose = joint(VNHumanBodyPoseObservation.JointName.nose)
            obs.leftShoulder = joint(VNHumanBodyPoseObservation.JointName.leftShoulder)
            obs.rightShoulder = joint(VNHumanBodyPoseObservation.JointName.rightShoulder)
        }
        obs.handsVisible = (handRequest.results ?? []).filter { $0.confidence >= minHandConfidence }.count
        return obs
    }

    /// Luminancia media, muestreando 1 de cada 16 píxeles por eje.
    /// Acepta 420f (plano Y) y 32BGRA (que usa MediaPipe).
    static func meanLuma(_ pb: CVPixelBuffer) -> Double? {
        if CVPixelBufferGetPixelFormatType(pb) == kCVPixelFormatType_32BGRA { return meanLumaBGRA(pb) }
        guard CVPixelBufferGetPlaneCount(pb) >= 1 else { return nil }
        CVPixelBufferLockBaseAddress(pb, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(pb, .readOnly) }
        guard let base = CVPixelBufferGetBaseAddressOfPlane(pb, 0) else { return nil }
        let w = CVPixelBufferGetWidthOfPlane(pb, 0), h = CVPixelBufferGetHeightOfPlane(pb, 0)
        let stride = CVPixelBufferGetBytesPerRowOfPlane(pb, 0)
        let ptr = base.assumingMemoryBound(to: UInt8.self)
        var sum = 0, n = 0
        for y in Swift.stride(from: 0, to: h, by: 16) {
            let row = ptr + y * stride
            for x in Swift.stride(from: 0, to: w, by: 16) { sum += Int(row[x]); n += 1 }
        }
        return n > 0 ? Double(sum) / Double(n) / 255.0 : nil
    }

    private static func meanLumaBGRA(_ pb: CVPixelBuffer) -> Double? {
        CVPixelBufferLockBaseAddress(pb, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(pb, .readOnly) }
        guard let base = CVPixelBufferGetBaseAddress(pb) else { return nil }
        let w = CVPixelBufferGetWidth(pb), h = CVPixelBufferGetHeight(pb)
        let stride = CVPixelBufferGetBytesPerRow(pb)
        let ptr = base.assumingMemoryBound(to: UInt8.self)
        var sum = 0, n = 0
        for y in Swift.stride(from: 0, to: h, by: 16) {
            let row = ptr + y * stride
            for x in Swift.stride(from: 0, to: w, by: 16) {
                let px = row + x * 4 // B, G, R, A
                sum += (29 * Int(px[0]) + 150 * Int(px[1]) + 77 * Int(px[2])) >> 8 // Rec.601
                n += 1
            }
        }
        return n > 0 ? Double(sum) / Double(n) / 255.0 : nil
    }
}
