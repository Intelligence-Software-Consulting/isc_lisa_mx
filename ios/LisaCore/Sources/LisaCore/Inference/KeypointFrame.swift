import Foundation

/// Distribución de los 226 valores por cuadro: [POSE 100 | LH 63 | RH 63].
public enum KeypointLayout {
    public static let poseLandmarks = 25
    public static let poseValues = 4          // x, y, z, visibility
    public static let handLandmarks = 21
    public static let handValues = 3          // x, y, z

    public static let poseLength = poseLandmarks * poseValues   // 100
    public static let handLength = handLandmarks * handValues   // 63

    public static let poseOffset = 0
    public static let leftHandOffset = poseLength                // 100
    public static let rightHandOffset = poseLength + handLength  // 163
    public static let featuresPerFrame = poseLength + 2 * handLength // 226
}

public struct Landmark3D: Sendable, Equatable {
    public var x: Float, y: Float, z: Float
    public init(x: Float, y: Float, z: Float) { self.x = x; self.y = y; self.z = z }
}

public struct PoseLandmark: Sendable, Equatable {
    public var x: Float, y: Float, z: Float, visibility: Float
    public init(x: Float, y: Float, z: Float, visibility: Float) {
        self.x = x; self.y = y; self.z = z; self.visibility = visibility
    }
}

/// Un cuadro de puntos ya en el espacio del modelo: imagen sin espejo, coordenadas
/// crudas de MediaPipe, manos con la etiqueta (left/right) que asigna MediaPipe.
public struct KeypointFrame: Sendable, Equatable {
    public let values: [Float]
    public let hasPose: Bool
    public let hasLeftHand: Bool
    public let hasRightHand: Bool
    public let timestamp: TimeInterval

    /// Ensambla el vector de 226. Los bloques ausentes se rellenan con ceros (contrato §3).
    /// - Parameter pose: landmarks 0…32 o 0…24 de pose; solo se usan los 25 primeros.
    public init(pose: [PoseLandmark]?, leftHand: [Landmark3D]?, rightHand: [Landmark3D]?,
                timestamp: TimeInterval) throws {
        var v = [Float](repeating: 0, count: KeypointLayout.featuresPerFrame)
        if let pose {
            guard pose.count >= KeypointLayout.poseLandmarks else {
                throw KeypointError.wrongLandmarkCount(block: "pose", got: pose.count)
            }
            for i in 0..<KeypointLayout.poseLandmarks {
                let p = pose[i], o = KeypointLayout.poseOffset + i * 4
                v[o] = p.x; v[o + 1] = p.y; v[o + 2] = p.z; v[o + 3] = p.visibility
            }
        }
        for (hand, offset, name) in [(leftHand, KeypointLayout.leftHandOffset, "left_hand"),
                                     (rightHand, KeypointLayout.rightHandOffset, "right_hand")] {
            guard let hand else { continue }
            guard hand.count == KeypointLayout.handLandmarks else {
                throw KeypointError.wrongLandmarkCount(block: name, got: hand.count)
            }
            for i in 0..<KeypointLayout.handLandmarks {
                let p = hand[i], o = offset + i * 3
                v[o] = p.x; v[o + 1] = p.y; v[o + 2] = p.z
            }
        }
        self.values = v
        self.hasPose = pose != nil
        self.hasLeftHand = leftHand != nil
        self.hasRightHand = rightHand != nil
        self.timestamp = timestamp
    }

    /// Regla de admisión del contrato: pose y al menos una mano.
    public var isAdmissible: Bool { hasPose && (hasLeftHand || hasRightHand) }
}

public enum KeypointError: Error, Equatable {
    case wrongLandmarkCount(block: String, got: Int)
}
