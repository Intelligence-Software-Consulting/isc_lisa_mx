import XCTest
@testable import LisaCore

final class PracticeAndResampleTests: XCTestCase {
    private func output(_ pairs: [Int: Float], n: Int = 5) -> ModelOutput {
        var p = [Float](repeating: 0, count: n)
        let rest = (1 - pairs.values.reduce(0, +)) / Float(n - pairs.count)
        for i in 0..<n { p[i] = pairs[i] ?? rest }
        return ModelOutput(probabilities: p, latency: 0)
    }

    func testCandidatesAreAveragedAndSorted() {
        var t = CandidateTracker(window: 2)
        t.ingest(output([0: 0.6, 1: 0.3]))
        t.ingest(output([1: 0.7, 2: 0.2]))
        let top = t.top(3)
        XCTAssertEqual(top.map(\.index), [1, 0, 2])
        XCTAssertEqual(top[0].probability, 0.5, accuracy: 1e-5)
        XCTAssertEqual(t.rank(of: 0)?.rank, 2)
    }

    func testPracticePerfectWhenTargetIsFirst() {
        var e = PracticeEvaluator(target: 2, minPredictions: 3, maxPredictions: 10, averageWindow: 3)
        var v: PracticeEvaluator.Verdict = .pending
        for _ in 0..<3 { v = e.ingest(output([2: 0.5, 0: 0.2])) }
        guard case .perfect = v else { return XCTFail("\(v)") }
    }

    func testPracticeCloseWhenTargetStaysInTopThree() {
        var e = PracticeEvaluator(target: 2, minPredictions: 2, maxPredictions: 6, averageWindow: 3)
        var v: PracticeEvaluator.Verdict = .pending
        for _ in 0..<6 { v = e.ingest(output([0: 0.5, 2: 0.3])) }
        XCTAssertEqual(v, .close(rank: 2, probability: 0.3))
    }

    func testPracticeTryAgainWhenTargetNeverShowsUp() {
        var e = PracticeEvaluator(target: 4, minPredictions: 2, maxPredictions: 5, averageWindow: 3)
        var v: PracticeEvaluator.Verdict = .pending
        for _ in 0..<5 { v = e.ingest(output([0: 0.4, 1: 0.3, 2: 0.25])) }
        guard case .tryAgain = v else { return XCTFail("\(v)") }
    }

    private func frame(_ marker: Float, t: Double) throws -> KeypointFrame {
        let pose = Array(repeating: PoseLandmark(x: marker, y: 0.5, z: 0, visibility: 1), count: 33)
        let hand = Array(repeating: Landmark3D(x: 0.3, y: 0.6, z: 0), count: 21)
        return try KeypointFrame(pose: pose, leftHand: nil, rightHand: hand, timestamp: t)
    }

    func testAt30FpsResamplingKeepsTheSameFrames() throws {
        var a = SequenceWindow(resampleFps: nil), b = SequenceWindow(resampleFps: 30)
        for i in 0..<40 {
            let f = try frame(Float(i) / 100, t: Double(i) / 30)
            _ = a.push(f); _ = b.push(f)
        }
        XCTAssertEqual(a.tensor(), b.tensor())
    }

    func testAt15FpsWindowCoversOneSecond() throws {
        var w = SequenceWindow(resampleFps: 30)
        var firstReady: Int?
        for i in 0..<40 {
            if w.push(try frame(Float(i) / 100, t: Double(i) / 15)) == .readyForInference, firstReady == nil { firstReady = i }
        }
        // A 15 FPS, 1 s ≈ 15 cuadros: lista mucho antes de juntar 30 cuadros.
        XCTAssertEqual(firstReady, 15)
        let sel = w.selectedFrames()
        XCTAssertEqual(sel.count, 30)
        let span = sel.last!.timestamp - sel.first!.timestamp
        XCTAssertEqual(span, 29.0 / 30.0, accuracy: 1.0 / 15.0 + 1e-9)
        // Cada cuadro real se repite ~2 veces, en orden.
        XCTAssertEqual(sel.map(\.timestamp), sel.map(\.timestamp).sorted())
    }
}
