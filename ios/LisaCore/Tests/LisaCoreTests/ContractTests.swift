import XCTest
@testable import LisaCore

final class ContractTests: XCTestCase {
    func testModelContractDecodesAndValidates() throws {
        let c = try Fixtures.contract()
        XCTAssertNoThrow(try c.validate())
        XCTAssertEqual(c.model.id, "msl150-v46-lstm-64-128")
        XCTAssertEqual(c.model.sha256, "0e10c09dd57f52615108b956a76623a721a85930e88f22b55754b1869ab9372f")
        XCTAssertEqual(c.input.shape, [1, 30, 226])
        XCTAssertEqual(c.keypoints.blocks.map(\.offset), [0, 100, 163])
        XCTAssertFalse(c.camera.mirrorModelInput)
        XCTAssertFalse(c.camera.mirrorPreview, "cámara trasera por omisión (15-dic)")
        XCTAssertEqual(c.sequence.temporalOrder, "oldest_first")
        XCTAssertEqual(c.labels.count, try Fixtures.labels().count)
        XCTAssertEqual(c.landmarker.mobileOptions["minPoseDetectionConfidence"], 0.85)
        XCTAssertEqual(c.landmarker.mobileOptions["minHandLandmarksConfidence"], 0.25)
        XCTAssertNil(c.landmarker.mobileOptions["note"], "los textos no son umbrales")
    }

    func testLabelsOrderIsNotAlphabetical() throws {
        let l = try Fixtures.labels()
        XCTAssertEqual(l.count, 150)
        XCTAssertEqual(l[0]?.id, "hospital")
        XCTAssertEqual(l[1]?.id, "si")
        XCTAssertEqual(l[149]?.id, "pie")
        XCTAssertTrue(l.labels.allSatisfy { $0.id == $0.id.trimmingCharacters(in: .whitespaces) })
    }

    func testGuidanceMatchesCodeIssues() throws {
        let g = try Fixtures.guidance()
        XCTAssertEqual(g.timing.stableSecondsToReady, 0.7)
        XCTAssertEqual(Set(g.issues.map(\.id)), Set(FramingIssue.allCases.map(\.rawValue)))
        XCTAssertEqual(Set(g.issues.map(\.priority)).count, g.issues.count, "prioridades únicas")
    }

    func testGuidanceThresholdsContainTrainingPercentiles() throws {
        let g = try Fixtures.guidance(), ref = try Fixtures.contract().camera.framingReference
        let t = g.thresholds
        XCTAssertLessThanOrEqual(t.shoulderWidthX.min, ref.shoulderWidthX[0])
        XCTAssertGreaterThanOrEqual(t.shoulderWidthX.max, ref.shoulderWidthX[2])
        XCTAssertLessThanOrEqual(t.noseY.min, ref.nose.y[0])
        XCTAssertGreaterThanOrEqual(t.noseY.max, ref.nose.y[2])
        let center = (ref.leftShoulder.x[1] + ref.rightShoulder.x[1]) / 2
        XCTAssert((t.shoulderCenterX.min...t.shoulderCenterX.max).contains(center))
    }
}
