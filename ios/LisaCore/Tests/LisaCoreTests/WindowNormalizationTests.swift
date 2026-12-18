import XCTest
@testable import LisaCore

/// Paridad de la normalización por ventana (v2) y del modelo re-entrenado contra Python/Keras
/// (ml/fixtures/v2norm_parity.json, generado con ml/scripts/retrain/norm.py).
final class WindowNormalizationTests: XCTestCase {
    struct Fixture: Decodable {
        struct Case: Decodable { let raw: [Float]; let normalized: [Float]; let probabilities: [Float] }
        let aspect: Float
        let cases: [Case]
    }

    private func fixture() throws -> Fixture {
        let url = NativeEngineTests.repoRoot.appendingPathComponent("ml/fixtures/v2norm_parity.json")
        return try JSONDecoder().decode(Fixture.self, from: Data(contentsOf: url))
    }

    func testNormalizationMatchesPython() throws {
        let fx = try fixture()
        var worst: Float = 0
        for (i, c) in fx.cases.enumerated() {
            let out = WindowNormalization.apply(.v2, c.raw, imageAspect: fx.aspect)
            let d = zip(out, c.normalized).map { abs($0 - $1) }.max() ?? 0
            worst = max(worst, d)
            XCTAssertLessThan(d, 1e-4, "caso \(i)")
        }
        print("Máxima diferencia normalización |Swift - Python| = \(worst)")
    }

    func testNoneLeavesInputUntouched() throws {
        let raw = try fixture().cases[0].raw
        XCTAssertEqual(WindowNormalization.apply(.none, raw, imageAspect: 9 / 16), raw)
        XCTAssertEqual(WindowNormalization.Kind(manifestValue: nil), .none)
        XCTAssertEqual(WindowNormalization.Kind(manifestValue: "window_norm_v2"), .v2)
    }

    func testRetrainedModelEndToEndMatchesKeras() async throws {
        let dir = NativeEngineTests.repoRoot.appendingPathComponent("ios/App/Model")
        let bin = dir.appendingPathComponent("lstm_64_128_v2norm.weights.bin")
        guard FileManager.default.fileExists(atPath: bin.path) else { throw XCTSkip("Faltan los pesos v2") }
        let w = try LSTMWeights(manifestData: Data(contentsOf: dir.appendingPathComponent("lstm_64_128_v2norm.weights.json")),
                                weightsData: Data(contentsOf: bin))
        XCTAssertEqual(w.manifest.preprocessing, "window_norm_v2")
        let engine = NativeLSTMEngine(weights: w)
        let fx = try fixture()
        var worst: Float = 0
        for c in fx.cases {
            let out = try await engine.predict(try ModelInput(values: c.raw, imageAspect: fx.aspect))
            let d = zip(out.probabilities, c.probabilities).map { abs($0 - $1) }.max() ?? 0
            worst = max(worst, d)
            XCTAssertLessThan(d, 1e-3)
        }
        print("Máxima diferencia modelo v2 |Swift - Keras| = \(worst)")
    }
}
