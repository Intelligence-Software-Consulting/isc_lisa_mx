import Foundation

/// Convierte la salida de MediaPipe Holistic (cualquier plataforma) en:
/// - el `KeypointFrame` de 226 valores que consume el modelo (contrato §3), y
/// - la `BodyObservation` que usa la guía de encuadre.
/// Es pura para que Android pueda replicarla y para probarla sin cámara.
public enum HolisticConversion {
    /// Índices de pose de MediaPipe usados por la guía.
    public static let noseIndex = 0
    public static let leftShoulderIndex = 11
    public static let rightShoulderIndex = 12

    /// - Parameters:
    ///   - pose: 33 landmarks de pose (x, y, z, visibility) en la imagen SIN espejo, o `nil`.
    ///   - leftHand / rightHand: 21 landmarks con la etiqueta que da MediaPipe (anatómica), o `nil`.
    public static func convert(pose: [PoseLandmark]?, leftHand: [Landmark3D]?, rightHand: [Landmark3D]?,
                               timestamp: TimeInterval, isLandscape: Bool, meanLuma: Double?) throws
        -> (frame: KeypointFrame, observation: BodyObservation) {
        let pose = (pose?.count ?? 0) >= KeypointLayout.poseLandmarks ? pose : nil
        let left = leftHand?.count == KeypointLayout.handLandmarks ? leftHand : nil
        let right = rightHand?.count == KeypointLayout.handLandmarks ? rightHand : nil
        let frame = try KeypointFrame(pose: pose, leftHand: left, rightHand: right, timestamp: timestamp)

        func joint(_ i: Int) -> Joint? {
            guard let p = pose?[i] else { return nil }
            return Joint(x: Double(p.x), y: Double(p.y), confidence: Double(p.visibility))
        }
        let obs = BodyObservation(timestamp: timestamp,
                                  nose: joint(noseIndex),
                                  leftShoulder: joint(leftShoulderIndex),
                                  rightShoulder: joint(rightShoulderIndex),
                                  handsVisible: (left == nil ? 0 : 1) + (right == nil ? 0 : 1),
                                  meanLuma: meanLuma,
                                  isLandscape: isLandscape)
        return (frame, obs)
    }
}
