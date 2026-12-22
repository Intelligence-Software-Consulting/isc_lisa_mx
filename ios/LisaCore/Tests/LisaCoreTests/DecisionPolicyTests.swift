import XCTest
@testable import LisaCore

final class DecisionPolicyTests: XCTestCase {
    private func out(_ i: Int, _ p: Float, n: Int = 150) -> ModelOutput {
        var probs = [Float](repeating: (1 - p) / Float(n - 1), count: n)
        probs[i] = p
        return ModelOutput(probabilities: probs, latency: 0)
    }

    /// 7 ventanas seguidas (0.47 s a 30 FPS con paso 2) con p ≥ 0.9 → se acepta una vez.
    func testAcceptsAfterStableRun() {
        var d = DecisionPolicy()
        for k in 0..<6 { XCTAssertEqual(d.ingest(out(7, 0.95), at: Double(k) / 15), .pending) }
        XCTAssertEqual(d.ingest(out(7, 0.95), at: 6.0 / 15), .accepted(index: 7, probability: 0.95))
        XCTAssertEqual(d.ingest(out(7, 0.95), at: 7.0 / 15), .pending, "una sola vez por racha")
        XCTAssertEqual(d.tokens, [7])
    }

    /// Una transición segura pero corta (≤0.35 s) no se acepta: era la causa de las palabras «previas».
    func testShortConfidentRunIsIgnored() {
        var d = DecisionPolicy()
        for k in 0..<5 { XCTAssertEqual(d.ingest(out(3, 0.99), at: Double(k) / 15), .pending) }
        for k in 5..<15 { _ = d.ingest(out(9, 0.99), at: Double(k) / 15) }
        XCTAssertEqual(d.tokens, [9])
    }

    func testRejectsLowConfidence() {
        var d = DecisionPolicy()
        for k in 0..<20 { XCTAssertEqual(d.ingest(out(3, 0.85), at: Double(k) / 15), .pending) }
        XCTAssertTrue(d.tokens.isEmpty)
        XCTAssertEqual(d.endEpisode(), .uncertain, "hubo intento pero nada seguro")
    }

    /// Una caída de confianza corta la racha.
    func testRunMustBeConsecutive() {
        var d = DecisionPolicy()
        for k in 0..<12 { _ = d.ingest(out(2, k % 4 == 3 ? 0.5 : 0.95), at: Double(k) / 15) }
        XCTAssertTrue(d.tokens.isEmpty)
    }

    /// Al bajar las manos sin palabra aceptada, gana la de más evidencia si es clara.
    func testEpisodeEndPicksClearWinner() {
        var d = DecisionPolicy()
        var t = 0.0
        for c in [4, 4, 4, 1, 4, 4, 1, 4] { _ = d.ingest(out(c, 0.95), at: t); t += 1.0 / 15 }
        guard case .accepted(let i, _) = d.endEpisode() else { return XCTFail() }
        XCTAssertEqual(i, 4)
        XCTAssertEqual(d.endEpisode(), .pending, "el episodio ya se cerró")
    }

    func testEpisodeEndWithoutClearWinnerIsUncertain() {
        var d = DecisionPolicy()
        var t = 0.0
        for c in [4, 1, 4, 1, 4, 1] { _ = d.ingest(out(c, 0.95), at: t); t += 1.0 / 15 }
        XCTAssertEqual(d.endEpisode(), .uncertain)
    }

    func testDoesNotRepeatConsecutiveWordsAndKeepsFive() {
        var d = DecisionPolicy()
        for i in [0, 0, 1, 2, 3, 4, 5, 6] {
            for k in 0..<8 { _ = d.ingest(out(i, 0.95), at: Double(k) / 15) }
            d.reset()
        }
        XCTAssertEqual(d.tokens, [2, 3, 4, 5, 6])
    }

    func testSimulatedEngineIsFlaggedAndScripted() async throws {
        let e = SimulatedInferenceEngine(script: [4, nil], callsPerScriptItem: 2)
        XCTAssertEqual(e.descriptor.kind, .simulated)
        let input = try ModelInput(values: .init(repeating: 0, count: 30 * 226))
        let a = try await e.predict(input), b = try await e.predict(input), c = try await e.predict(input)
        XCTAssertEqual(a.top?.index, 4)
        XCTAssertEqual(b.top?.index, 4)
        XCTAssertLessThan(c.top?.probability ?? 1, 0.1, "salida incierta")
    }
}
