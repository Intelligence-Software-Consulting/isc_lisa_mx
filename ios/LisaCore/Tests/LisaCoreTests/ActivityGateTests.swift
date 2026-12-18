import XCTest
@testable import LisaCore

final class ActivityGateTests: XCTestCase {
    struct Raw: Decodable { struct S: Decodable { let label: String; let frames: [[Float]] }; let sequences: [S] }

    func testAllTrainingWindowsPass() throws {
        let raw = try JSONDecoder().decode(Raw.self, from: Data(contentsOf:
            NativeEngineTests.repoRoot.appendingPathComponent("ml/fixtures/v46_sequences_raw.json")))
        let gate = SigningActivityGate()
        for s in raw.sequences {
            XCTAssertTrue(gate.isSigning(values: s.frames.flatMap { $0 }, frames: s.frames.count, imageAspect: 9.0 / 16.0), s.label)
        }
    }

    /// La misma persona con las manos colgando a la altura de la cadera: no es una seña.
    func testHandsRestingAtHipsAreIdle() throws {
        let raw = try JSONDecoder().decode(Raw.self, from: Data(contentsOf:
            NativeEngineTests.repoRoot.appendingPathComponent("ml/fixtures/v46_sequences_raw.json")))
        var frames = raw.sequences[0].frames
        for i in frames.indices {
            for o in [100, 163] where frames[i][o] != 0 || frames[i][o + 1] != 0 {
                for j in 0..<21 { frames[i][o + j * 3 + 1] = 0.93 } // muñeca y dedos a la altura de la cadera
            }
        }
        XCTAssertFalse(SigningActivityGate().isSigning(values: frames.flatMap { $0 }, frames: frames.count, imageAspect: 9.0 / 16.0))
    }
}
