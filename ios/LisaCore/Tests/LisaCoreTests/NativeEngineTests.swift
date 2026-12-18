import XCTest
@testable import LisaCore

/// Paridad del motor nativo contra Keras 2.13 (ml/fixtures/v46_parity.json).
/// Necesita los pesos exportados en ios/App/Model (privados, fuera de Git); si faltan, se omite.
final class NativeEngineTests: XCTestCase {
    struct Fixture: Decodable {
        struct Case: Decodable {
            let name: String
            let expected_class: Int?
            let input: [[Float]]
            let keras_probabilities: [Float]
        }
        let source_h5_sha256: String
        let cases: [Case]
    }

    static var repoRoot: URL {
        Fixtures.contractsDir.deletingLastPathComponent()
    }

    private func loadWeights() throws -> LSTMWeights {
        let dir = Self.repoRoot.appendingPathComponent("ios/App/Model")
        let bin = dir.appendingPathComponent("lstm_64_128_v46.weights.bin")
        let json = dir.appendingPathComponent("lstm_64_128_v46.weights.json")
        guard FileManager.default.fileExists(atPath: bin.path) else {
            throw XCTSkip("Faltan los pesos exportados: corre ml/scripts/export_weights.py")
        }
        return try LSTMWeights(manifestData: Data(contentsOf: json), weightsData: Data(contentsOf: bin),
                               expectedSourceSha256: try Fixtures.contract().model.sha256)
    }

    private func loadFixture() throws -> Fixture {
        let url = Self.repoRoot.appendingPathComponent("ml/fixtures/v46_parity.json")
        return try JSONDecoder().decode(Fixture.self, from: Data(contentsOf: url))
    }

    func testMatchesKerasElementByElement() throws {
        let model = NativeLSTMModel(weights: try loadWeights())
        let fx = try loadFixture()
        XCTAssertEqual(fx.source_h5_sha256, try Fixtures.contract().model.sha256)
        var worst: Float = 0
        for c in fx.cases {
            let probs = model.predict(c.input.flatMap { $0 })
            XCTAssertEqual(probs.count, 150)
            let diff = zip(probs, c.keras_probabilities).map { abs($0 - $1) }.max() ?? 0
            worst = max(worst, diff)
            // Tolerancia: float32 con distinto orden de sumas; 1e-4 en probabilidad es invisible para la decisión (umbral 0.8).
            XCTAssertLessThan(diff, 1e-4, c.name)
            let top = probs.enumerated().max { $0.element < $1.element }!.offset
            let kerasTop = c.keras_probabilities.enumerated().max { $0.element < $1.element }!.offset
            XCTAssertEqual(top, kerasTop, c.name)
        }
        print("Máxima diferencia |Swift - Keras| = \(worst)")
    }

    func testRealSequencesAreRecognizedWithContractLabels() throws {
        let model = NativeLSTMModel(weights: try loadWeights())
        let labels = try Fixtures.labels()
        var hits = 0, total = 0
        for c in try loadFixture().cases {
            guard let expected = c.expected_class else { continue }
            total += 1
            let probs = model.predict(c.input.flatMap { $0 })
            let top = probs.enumerated().max { $0.element < $1.element }!.offset
            if top == expected { hits += 1 } else { print("Fallo esperado por el modelo: \(c.name) → \(labels[top]?.id ?? "?")") }
        }
        // Keras también acierta 11 de 12 en estas muestras (muneca/500 → otra clase).
        XCTAssertEqual(hits, 11)
        XCTAssertEqual(total, 12)
    }

    func testEngineRejectsTamperedWeights() throws {
        let dir = Self.repoRoot.appendingPathComponent("ios/App/Model")
        let json = try Data(contentsOf: dir.appendingPathComponent("lstm_64_128_v46.weights.json"))
        guard FileManager.default.fileExists(atPath: dir.appendingPathComponent("lstm_64_128_v46.weights.bin").path) else {
            throw XCTSkip("sin pesos")
        }
        XCTAssertThrowsError(try LSTMWeights(manifestData: json, weightsData: Data(count: 16)))
        XCTAssertThrowsError(try LSTMWeights(manifestData: json, weightsData: Data(count: 189_502 * 4),
                                             expectedSourceSha256: "otro-modelo"))
    }

    func testEngineLatency() async throws {
        let engine = NativeLSTMEngine(weights: try loadWeights())
        XCTAssertEqual(engine.descriptor.kind, .native)
        let fx = try loadFixture()
        let input = try ModelInput(values: fx.cases[0].input.flatMap { $0 })
        try await engine.warmUp()
        let out = try await engine.predict(input)
        XCTAssertEqual(out.top?.index, 0)
        print("Latencia de una ventana: \(out.latency * 1000) ms")
    }
}
