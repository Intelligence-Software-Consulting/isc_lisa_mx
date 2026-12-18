import XCTest
@testable import LisaCore

/// De punta a punta sin cámara: secuencias reales del entrenamiento → ventana → motor nativo → votación.
final class PipelineTests: XCTestCase {
    private func frames(from rows: [[Float]], t0: Double) throws -> [KeypointFrame] {
        try rows.enumerated().map { i, r in
            let pose = (0..<25).map { j in PoseLandmark(x: r[j*4], y: r[j*4+1], z: r[j*4+2], visibility: r[j*4+3]) }
                + Array(repeating: PoseLandmark(x: 0, y: 0, z: 0, visibility: 0), count: 8)
            func hand(_ o: Int) -> [Landmark3D]? {
                let v = Array(r[o..<o+63]); guard v.contains(where: { $0 != 0 }) else { return nil }
                return (0..<21).map { Landmark3D(x: v[$0*3], y: v[$0*3+1], z: v[$0*3+2]) }
            }
            let poseOrNil = r[0..<100].contains(where: { $0 != 0 }) ? pose : nil
            return try HolisticConversion.convert(pose: poseOrNil, leftHand: hand(100), rightHand: hand(163),
                                                  timestamp: t0 + Double(i) / 30, isLandscape: true, meanLuma: 0.5).frame
        }
    }

    func testConversionRebuildsTheTrainingVectorExactly() throws {
        let fx = try JSONDecoder().decode(NativeEngineTests.Fixture.self, from: Data(contentsOf:
            NativeEngineTests.repoRoot.appendingPathComponent("ml/fixtures/v46_parity.json")))
        for c in fx.cases.prefix(12) {
            let rebuilt = try frames(from: c.input, t0: 0)
            for (f, row) in zip(rebuilt, c.input) { XCTAssertEqual(f.values, row, c.name) }
        }
    }

    func testObservationUsesPoseShouldersAndHandCount() throws {
        var pose = Array(repeating: PoseLandmark(x: 0.5, y: 0.5, z: 0, visibility: 0.9), count: 33)
        pose[11] = PoseLandmark(x: 0.6, y: 0.47, z: 0, visibility: 0.99)
        pose[12] = PoseLandmark(x: 0.42, y: 0.47, z: 0, visibility: 0.98)
        let hand = Array(repeating: Landmark3D(x: 0.3, y: 0.6, z: 0), count: 21)
        let (f, o) = try HolisticConversion.convert(pose: pose, leftHand: nil, rightHand: hand, timestamp: 1, isLandscape: true, meanLuma: nil)
        XCTAssertTrue(f.isAdmissible)
        XCTAssertEqual(o.handsVisible, 1)
        XCTAssertEqual(o.leftShoulder?.x ?? 0, 0.6, accuracy: 1e-6)
        XCTAssertEqual(o.rightShoulder?.x ?? 0, 0.42, accuracy: 1e-6)
    }

    func testRealSignIsAcceptedThroughVoting() async throws {
        let weightsDir = NativeEngineTests.repoRoot.appendingPathComponent("ios/App/Model")
        guard FileManager.default.fileExists(atPath: weightsDir.appendingPathComponent("lstm_64_128_v46.weights.bin").path) else {
            throw XCTSkip("sin pesos")
        }
        let weights = try LSTMWeights(
            manifestData: Data(contentsOf: weightsDir.appendingPathComponent("lstm_64_128_v46.weights.json")),
            weightsData: Data(contentsOf: weightsDir.appendingPathComponent("lstm_64_128_v46.weights.bin")))
        let engine = NativeLSTMEngine(weights: weights)
        let fx = try JSONDecoder().decode(NativeEngineTests.Fixture.self, from: Data(contentsOf:
            NativeEngineTests.repoRoot.appendingPathComponent("ml/fixtures/v46_parity.json")))
        var pipeline = RecognitionPipeline(contract: try Fixtures.contract())

        // "yo" (clase 7) seguida de "si" (clase 1), como una persona signando dos palabras.
        let stream = try frames(from: fx.cases[2].input, t0: 0) + frames(from: fx.cases[2].input, t0: 1)
            + frames(from: fx.cases[1].input, t0: 2) + frames(from: fx.cases[1].input, t0: 3)
        var accepted: [Int] = []
        for f in stream {
            if case .infer(let input) = pipeline.ingest(f) {
                if case .accepted(let i, _) = pipeline.handle(try await engine.predict(input)) { accepted.append(i) }
            }
        }
        XCTAssertEqual(accepted.first, 7)
        XCTAssertTrue(accepted.contains(1), "debería llegar a aceptar 'si': \(accepted)")
    }

    func testFlatOutputsEndInUncertain() {
        var p = RecognitionPipeline(contract: try! Fixtures.contract(), uncertainAfterPredictions: 5)
        let flat = ModelOutput(probabilities: .init(repeating: 1 / 150, count: 150), latency: 0)
        let results = (0..<7).map { _ in p.handle(flat) }
        XCTAssertEqual(results.filter { $0 == .uncertain }.count, 1, "se avisa una sola vez")
        XCTAssertEqual(results[4], .uncertain)
    }
}
