import XCTest
@testable import LisaCore

final class DecisionPolicyTests: XCTestCase {
    private func out(_ i: Int, _ p: Float, n: Int = 150) -> ModelOutput {
        var probs = [Float](repeating: (1 - p) / Float(n - 1), count: n)
        probs[i] = p
        return ModelOutput(probabilities: probs, latency: 0)
    }

    func testAcceptsWhenConfidentAndMajority() {
        var d = DecisionPolicy()
        XCTAssertEqual(d.ingest(out(7, 0.95)), .accepted(index: 7, probability: 0.95))
        XCTAssertEqual(d.ingest(out(7, 0.95)), .repeated(index: 7), "no repite consecutivas")
        XCTAssertEqual(d.tokens, [7])
    }

    func testRejectsLowConfidence() {
        var d = DecisionPolicy()
        for _ in 0..<10 { XCTAssertEqual(d.ingest(out(3, 0.79)), .pending) }
        XCTAssertTrue(d.tokens.isEmpty)
    }

    func testRequiresModeOfLastTen() {
        var d = DecisionPolicy()
        for _ in 0..<6 { _ = d.ingest(out(1, 0.6)) }
        XCTAssertEqual(d.ingest(out(2, 0.9)), .pending, "2 no es la moda")
        for _ in 0..<3 { XCTAssertEqual(d.ingest(out(2, 0.9)), .pending) }
        // Ventana: 1×5, 2×5 → empate; gana la más reciente (2) y además es la actual.
        XCTAssertEqual(d.ingest(out(2, 0.9)), .accepted(index: 2, probability: 0.9))
    }

    func testKeepsAtMostFiveTokens() {
        var d = DecisionPolicy()
        for i in 0..<7 {
            d.reset()
            _ = d.ingest(out(i, 0.95))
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
