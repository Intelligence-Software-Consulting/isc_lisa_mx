import Foundation

/// Evalúa un cuadro aislado y devuelve todos los problemas, del más prioritario al menos.
/// La estabilidad del torso necesita historia, así que se mide aquí con un suavizado simple.
public struct FramingEvaluator: Sendable {
    public let guidance: FramingGuidance
    private var lastTorso: (x: Double, y: Double, t: TimeInterval)?
    private var smoothedSpeed: Double = 0

    public init(guidance: FramingGuidance) { self.guidance = guidance }

    public mutating func reset() { lastTorso = nil; smoothedSpeed = 0 }

    public mutating func evaluate(_ o: BodyObservation) -> [FramingIssue] {
        let th = guidance.thresholds
        let pos = guidance.positionThresholds(landscape: o.isLandscape)
        var issues: [FramingIssue] = []

        if !o.isLandscape && !guidance.orientation.allowPortrait { issues.append(.rotateDevice) }
        if let luma = o.meanLuma, luma < th.minMeanLuma { issues.append(.lowLight) }

        func ok(_ j: Joint?) -> Joint? {
            guard let j, j.confidence >= th.minJointConfidence else { return nil }
            return j
        }
        let nose = ok(o.nose), ls = ok(o.leftShoulder), rs = ok(o.rightShoulder)

        if nose == nil && ls == nil && rs == nil {
            issues.append(.noPerson)
            lastTorso = nil
            return sorted(issues)
        }

        if let ls, let rs {
            let width = abs(ls.x - rs.x)
            if width > pos.shoulderWidthX.max { issues.append(.tooClose) }
            if width < pos.shoulderWidthX.min { issues.append(.tooFar) }

            // En la imagen sin espejo, el lado derecho del señante queda a la izquierda.
            // Si el centro está demasiado a la izquierda, la persona está corrida a SU derecha
            // y debe moverse a SU izquierda (en la vista espejo también se ve a la derecha).
            let cx = (ls.x + rs.x) / 2
            if cx < pos.shoulderCenterX.min { issues.append(.moveLeft) }
            if cx > pos.shoulderCenterX.max { issues.append(.moveRight) }

            let cy = (ls.y + rs.y) / 2
            updateSpeed(x: cx, y: cy, t: o.timestamp)
            if smoothedSpeed > th.maxTorsoSpeedPerSecond { issues.append(.holdSteady) }
        } else {
            issues.append(.centerFace)
            lastTorso = nil
        }

        if let nose {
            // Cabeza muy arriba: el teléfono está bajo. Cabeza muy abajo: el teléfono está alto.
            if nose.y < pos.noseY.min { issues.append(.raisePhone) }
            if nose.y > pos.noseY.max { issues.append(.lowerPhone) }
        } else {
            issues.append(.centerFace)
        }

        if o.handsVisible < th.minHandsVisible { issues.append(.showHands) }

        return sorted(Array(Set(issues)))
    }

    private mutating func updateSpeed(x: Double, y: Double, t: TimeInterval) {
        defer { lastTorso = (x, y, t) }
        guard let last = lastTorso else { return }
        let dt = t - last.t
        guard dt > 0.001, dt < 1 else { return }
        let v = hypot(x - last.x, y - last.y) / dt
        // Media móvil exponencial con constante de tiempo ~0.3 s.
        let alpha = min(1, dt / 0.3)
        smoothedSpeed += alpha * (v - smoothedSpeed)
    }

    private func sorted(_ xs: [FramingIssue]) -> [FramingIssue] {
        xs.sorted { guidance.priority(of: $0) < guidance.priority(of: $1) }
    }
}
