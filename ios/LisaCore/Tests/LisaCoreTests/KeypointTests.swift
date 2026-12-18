import XCTest
@testable import LisaCore

final class KeypointTests: XCTestCase {
    private func pose(_ base: Float) -> [PoseLandmark] {
        (0..<33).map { i in PoseLandmark(x: base + Float(i), y: base + Float(i) + 0.1, z: base + Float(i) + 0.2, visibility: 0.9) }
    }
    private func hand(_ base: Float) -> [Landmark3D] {
        (0..<21).map { i in Landmark3D(x: base + Float(i), y: base + Float(i) + 0.1, z: base + Float(i) + 0.2) }
    }

    func testLayoutIsPoseLeftRight() throws {
        let f = try KeypointFrame(pose: pose(0), leftHand: hand(1000), rightHand: hand(2000), timestamp: 0)
        XCTAssertEqual(f.values.count, 226)
        XCTAssertEqual(f.values[0], 0)          // pose 0 x
        XCTAssertEqual(f.values[3], 0.9)        // pose 0 visibility
        XCTAssertEqual(f.values[96], 24)        // pose 24 x (se descartan 25–32)
        XCTAssertEqual(f.values[100], 1000)     // LH 0 x
        XCTAssertEqual(f.values[162], 1020.2, accuracy: 1e-3) // LH 20 z
        XCTAssertEqual(f.values[163], 2000)     // RH 0 x
        XCTAssertEqual(f.values[225], 2020.2, accuracy: 1e-3) // RH 20 z
    }

    func testMissingBlocksAreZeroAndAdmission() throws {
        let onlyPose = try KeypointFrame(pose: pose(1), leftHand: nil, rightHand: nil, timestamp: 0)
        XCTAssertTrue(onlyPose.values[100...].allSatisfy { $0 == 0 })
        XCTAssertFalse(onlyPose.isAdmissible)
        let poseRight = try KeypointFrame(pose: pose(1), leftHand: nil, rightHand: hand(5), timestamp: 0)
        XCTAssertTrue(poseRight.isAdmissible)
        XCTAssertTrue(poseRight.values[100..<163].allSatisfy { $0 == 0 })
        let handsOnly = try KeypointFrame(pose: nil, leftHand: hand(5), rightHand: nil, timestamp: 0)
        XCTAssertFalse(handsOnly.isAdmissible)
    }

    func testWrongHandCountThrows() {
        XCTAssertThrowsError(try KeypointFrame(pose: nil, leftHand: Array(hand(0).prefix(20)), rightHand: nil, timestamp: 0))
    }

    func testWindowIsOldestFirstAndStride() throws {
        var w = SequenceWindow(capacity: 30, stride: 2)
        var emits: [Int] = []
        for i in 0..<40 {
            let f = try KeypointFrame(pose: pose(Float(i)), leftHand: nil, rightHand: hand(0), timestamp: Double(i))
            if w.push(f) == .readyForInference { emits.append(i) }
        }
        XCTAssertEqual(emits, [29, 31, 33, 35, 37, 39])
        let t = try XCTUnwrap(w.tensor())
        XCTAssertEqual(t.count, 30 * 226)
        XCTAssertEqual(t[0], 10, "el primer cuadro del tensor es el más antiguo (i = 10)")
        XCTAssertEqual(t[29 * 226], 39, "el último es el más reciente")
    }

    func testRejectedFramesAreNotPaddedAndLongAbsenceResets() throws {
        var w = SequenceWindow(capacity: 30, stride: 2, resetAfterNoHands: 15, resetAfterNoPose: 15)
        for i in 0..<10 { w.push(try KeypointFrame(pose: pose(Float(i)), leftHand: hand(0), rightHand: nil, timestamp: 0)) }
        XCTAssertEqual(w.count, 10)
        for _ in 0..<14 { XCTAssertEqual(w.push(try KeypointFrame(pose: pose(0), leftHand: nil, rightHand: nil, timestamp: 0)), .rejected) }
        XCTAssertEqual(w.count, 10, "manos fuera un momento: se conserva la ventana")
        XCTAssertEqual(w.push(try KeypointFrame(pose: pose(0), leftHand: nil, rightHand: nil, timestamp: 0)), .reset)
        XCTAssertEqual(w.count, 0)
    }

    func testModelInputShape() {
        XCTAssertThrowsError(try ModelInput(values: [0, 1]))
        XCTAssertNoThrow(try ModelInput(values: .init(repeating: 0, count: 30 * 226)))
    }
}
