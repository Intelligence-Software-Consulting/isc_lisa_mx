import Foundation

/// Punto 2D normalizado en la imagen SIN espejo, origen arriba a la izquierda.
public struct Joint: Sendable, Equatable {
    public var x: Double
    public var y: Double
    public var confidence: Double
    public init(x: Double, y: Double, confidence: Double) {
        self.x = x; self.y = y; self.confidence = confidence
    }
}

/// Lo mínimo que la guía de encuadre necesita de un cuadro. Lo puede llenar Apple Vision
/// (hito 3) o MediaPipe (hito 4); la lógica no depende del detector.
/// `left`/`right` son anatómicos del señante.
public struct BodyObservation: Sendable, Equatable {
    public var timestamp: TimeInterval
    public var nose: Joint?
    public var leftShoulder: Joint?
    public var rightShoulder: Joint?
    public var handsVisible: Int
    /// Luminancia media en [0,1]; `nil` si no se midió.
    public var meanLuma: Double?
    /// `true` si la imagen está en horizontal (ancho > alto).
    public var isLandscape: Bool

    public init(timestamp: TimeInterval, nose: Joint? = nil, leftShoulder: Joint? = nil,
                rightShoulder: Joint? = nil, handsVisible: Int = 0, meanLuma: Double? = nil,
                isLandscape: Bool = true) {
        self.timestamp = timestamp
        self.nose = nose
        self.leftShoulder = leftShoulder
        self.rightShoulder = rightShoulder
        self.handsVisible = handsVisible
        self.meanLuma = meanLuma
        self.isLandscape = isLandscape
    }
}
