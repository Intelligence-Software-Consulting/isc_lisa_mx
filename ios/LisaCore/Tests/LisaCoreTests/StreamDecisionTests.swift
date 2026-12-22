import XCTest
@testable import LisaCore

/// Flujo continuo simulado con señas reales del entrenamiento (22-dic-2026):
/// reposo → subir manos → seña → bajar manos → reposo. Las transiciones son las que antes
/// producían palabras «previas» falsas (p. ej. «perro» antes de «inyección»).
final class StreamDecisionTests: XCTestCase {
    struct Raw: Decodable { struct S: Decodable { let label: String; let class_index: Int; let frames: [[Float]] }; let sequences: [S] }

    static func restify(_ f: [Float], depth: Float = 1.5) -> [Float] {
        var r = f
        let sw = abs(f[44] - f[48]) * 16 / 9
        let shY = (f[45] + f[49]) / 2
        for o in [100, 163] where f[o] != 0 || f[o+1] != 0 {
            let dy = (shY + depth * sw) - f[o+1]
            for j in 0..<21 { r[o + j*3 + 1] += dy }
        }
        return r
    }
    static func lerp(_ a: [Float], _ b: [Float], _ t: Float) -> [Float] {
        zip(a, b).map { (x, y) in (x == 0 || y == 0) ? (t < 0.5 ? x : y) : x + (y - x) * t }
    }
    static func stream(_ frames: [[Float]], restN: Int = 15, trans: Int = 8) -> [[Float]] {
        let r0 = restify(frames.first!), r1 = restify(frames.last!)
        var s = Array(repeating: r0, count: restN)
        for k in 1...trans { s.append(lerp(r0, frames.first!, Float(k) / Float(trans + 1))) }
        s += frames
        for k in 1...trans { s.append(lerp(frames.last!, r1, Float(k) / Float(trans + 1))) }
        s += Array(repeating: r1, count: restN)
        return s
    }
    static func kf(_ r: [Float], t: Double) throws -> KeypointFrame {
        let pose = (0..<25).map { j in PoseLandmark(x: r[j*4], y: r[j*4+1], z: r[j*4+2], visibility: r[j*4+3]) }
            + Array(repeating: PoseLandmark(x: 0, y: 0, z: 0, visibility: 0), count: 8)
        func hand(_ o: Int) -> [Landmark3D]? {
            let v = Array(r[o..<o+63]); guard v.contains(where: { $0 != 0 }) else { return nil }
            return (0..<21).map { Landmark3D(x: v[$0*3], y: v[$0*3+1], z: v[$0*3+2]) }
        }
        return try HolisticConversion.convert(pose: pose, leftHand: hand(100), rightHand: hand(163),
                                              timestamp: t, isLandscape: true, meanLuma: 0.5).frame
    }

    func run(_ stream: [[Float]], engine: NativeLSTMEngine, labels: LabelSet) async throws -> [String] {
        var p = RecognitionPipeline(contract: try Fixtures.contract())
        var acc: [String] = []
        func note(_ d: RecognitionPipeline.Decision, _ tag: String) {
            switch d {
            case .accepted(let k, _): acc.append(labels[k]!.id + tag)
            case .uncertain: acc.append("?" + tag)
            default: break
            }
        }
        for (i, r) in stream.enumerated() {
            switch p.ingest(try Self.kf(r, t: Double(i) / 30)) {
            case .infer(let input): note(p.handle(try await engine.predict(input)), "")
            case .episodeEnded(let d): note(d, "(fin)")
            case .reset(let d): note(d, "(reset)")
            case .none: break
            }
        }
        return acc
    }

    func testOneWordPerSignWithoutPreviousWords() async throws {
        let dir = NativeEngineTests.repoRoot.appendingPathComponent("ios/App/Model")
        guard FileManager.default.fileExists(atPath: dir.appendingPathComponent("lstm_64_128_v2norm.weights.bin").path) else {
            throw XCTSkip("Faltan los pesos v2")
        }
        let w = try LSTMWeights(manifestData: Data(contentsOf: dir.appendingPathComponent("lstm_64_128_v2norm.weights.json")),
                                weightsData: Data(contentsOf: dir.appendingPathComponent("lstm_64_128_v2norm.weights.bin")))
        let engine = NativeLSTMEngine(weights: w)
        let labels = try LabelSet.load(from: Data(contentsOf: NativeEngineTests.repoRoot.appendingPathComponent("contracts/labels.v1.json")))
        let raw = try JSONDecoder().decode(Raw.self, from: Data(contentsOf: NativeEngineTests.repoRoot.appendingPathComponent("ml/fixtures/v46_sequences_raw.json")))
        var ok = 0
        for s in raw.sequences {
            let acc = try await run(Self.stream(s.frames, restN: 45), engine: engine, labels: labels)
            if acc.count == 1 && acc[0].hasPrefix(s.label) { ok += 1 }
            print("SIM \(s.label) -> \(acc)")
        }
        print("SIM aisladas correctas y sin extras: \(ok)/\(raw.sequences.count)")
        XCTAssertGreaterThanOrEqual(ok, raw.sequences.count - 1, "cada seña aislada debe dar una sola palabra, la correcta")
        // Dos señas seguidas sin bajar las manos.
        let seqs = raw.sequences
        for k in 0..<seqs.count - 1 {
            let a = seqs[k].frames, b = seqs[k + 1].frames
            var mid: [[Float]] = []
            for j in 1...8 { mid.append(Self.lerp(a.last!, b.first!, Float(j) / 9)) }
            let st = Self.stream(a + mid + b, restN: 45)
            let acc = try await run(st, engine: engine, labels: labels)
            print("SIM2 \(seqs[k].label)+\(seqs[k+1].label) -> \(acc)")
            let allowed = Set([seqs[k].label, seqs[k + 1].label])
            XCTAssertTrue(acc.allSatisfy { allowed.contains($0.replacingOccurrences(of: "(fin)", with: "")) },
                          "solo deben salir las dos palabras signadas: \(acc)")
        }
    }
}
