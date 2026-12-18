import Foundation

/// Puntos de referencia de la silueta guía, normalizados en la imagen SIN espejo.
/// Horizontal: medianas p50 del entrenamiento (contrato del modelo §6).
/// Vertical: geometría derivada de `framing_guidance.portrait.geometry`.
public struct SilhouetteGeometry: Sendable, Equatable {
    public let noseX: Double, noseY: Double
    public let rightShoulderX: Double, leftShoulderX: Double
    public let shoulderY: Double
    public let hipsY: Double

    public var shoulderWidth: Double { leftShoulderX - rightShoulderX }

    public static func landscape(_ ref: ModelContract.Camera.FramingReference) -> SilhouetteGeometry {
        SilhouetteGeometry(noseX: ref.nose.x[1], noseY: ref.nose.y[1],
                           rightShoulderX: ref.rightShoulder.x[1], leftShoulderX: ref.leftShoulder.x[1],
                           shoulderY: (ref.rightShoulder.y[1] + ref.leftShoulder.y[1]) / 2,
                           hipsY: min(ref.hipsY[1], 0.98))
    }

    public static func portrait(_ g: FramingGuidance.Portrait.Geometry) -> SilhouetteGeometry {
        SilhouetteGeometry(noseX: g.noseX, noseY: g.noseY,
                           rightShoulderX: g.rightShoulderX, leftShoulderX: g.leftShoulderX,
                           shoulderY: g.shoulderY, hipsY: min(g.hipsY, 0.98))
    }

    /// Observación sintética que coincide con la silueta (útil en pruebas y vistas previas).
    public func idealObservation(t: TimeInterval, landscape: Bool, hands: Int = 1) -> BodyObservation {
        BodyObservation(timestamp: t,
                        nose: Joint(x: noseX, y: noseY, confidence: 0.95),
                        leftShoulder: Joint(x: leftShoulderX, y: shoulderY, confidence: 0.95),
                        rightShoulder: Joint(x: rightShoulderX, y: shoulderY, confidence: 0.95),
                        handsVisible: hands, meanLuma: 0.5, isLandscape: landscape)
    }
}
