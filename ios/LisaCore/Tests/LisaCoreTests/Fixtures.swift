import Foundation
@testable import LisaCore

/// Lee los contratos reales desde `lisa-mx/contracts`, la misma carpeta que usa la app.
enum Fixtures {
    static var contractsDir: URL {
        URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent() // LisaCoreTests
            .deletingLastPathComponent() // Tests
            .deletingLastPathComponent() // LisaCore
            .deletingLastPathComponent() // ios
            .deletingLastPathComponent() // lisa-mx
            .appendingPathComponent("contracts")
    }
    static func data(_ name: String) throws -> Data {
        try Data(contentsOf: contractsDir.appendingPathComponent(name))
    }
    static func contract() throws -> ModelContract { try .load(from: data("model_contract.v1.json")) }
    static func labels() throws -> LabelSet { try .load(from: data("labels.v1.json")) }
    static func guidance() throws -> FramingGuidance { try .load(from: data("framing_guidance.v1.json")) }

    /// Persona bien encuadrada según la mediana p50 del contrato (imagen sin espejo).
    static func centered(t: TimeInterval, hands: Int = 1, dx: Double = 0, scale: Double = 1,
                         noseY: Double = 0.291, luma: Double? = 0.5, landscape: Bool = true) -> BodyObservation {
        let cx = 0.511 + dx, half = 0.091 * scale
        return BodyObservation(
            timestamp: t,
            nose: Joint(x: cx, y: noseY, confidence: 0.95),
            leftShoulder: Joint(x: cx + half, y: 0.474, confidence: 0.95),   // izquierdo anatómico → derecha de la imagen
            rightShoulder: Joint(x: cx - half, y: 0.47, confidence: 0.95),
            handsVisible: hands, meanLuma: luma, isLandscape: landscape)
    }
}
