import XCTest
@testable import LisaCore

final class RecognitionFlowTests: XCTestCase {
    func testHappyPath() {
        var f = RecognitionFlow()
        XCTAssertEqual(f.send(.permissionGranted), .cameraWarmup)
        XCTAssertEqual(f.send(.cameraStarted), .framing)
        XCTAssertEqual(f.send(.framingChanged(isReady: true)), .ready)
        XCTAssertEqual(f.send(.captureProgress(0.5)), .capture(progress: 0.5))
        XCTAssertEqual(f.send(.windowFull), .inference)
        XCTAssertEqual(f.send(.accepted(labelIndex: 7, probability: 0.9)), .result(labelIndex: 7, probability: 0.9))
        XCTAssertEqual(f.send(.resultShownLongEnough), .ready)
    }

    func testUncertainAndLosingFraming() {
        var f = RecognitionFlow()
        f.send(.permissionGranted); f.send(.cameraStarted); f.send(.framingChanged(isReady: true))
        f.send(.windowFull)
        XCTAssertEqual(f.send(.noConsensus), .uncertain)
        XCTAssertEqual(f.send(.framingChanged(isReady: false)), .framing)
    }

    func testPauseAndErrors() {
        var f = RecognitionFlow()
        XCTAssertEqual(f.send(.permissionDenied), .error(.cameraDenied))
        XCTAssertEqual(f.send(.permissionGranted), .cameraWarmup)
        f.send(.cameraStarted)
        XCTAssertEqual(f.send(.pause), .paused(resumeTo: .framing))
        XCTAssertEqual(f.send(.framingChanged(isReady: true)), .paused(resumeTo: .framing))
        XCTAssertEqual(f.send(.resume), .framing)
        XCTAssertEqual(f.send(.cameraFailed(.cameraInterrupted)), .error(.cameraInterrupted))
    }

    func testContinuousDecisionsArriveWithoutInferencePhase() {
        var f = RecognitionFlow()
        f.send(.permissionGranted); f.send(.cameraStarted); f.send(.framingChanged(isReady: true))
        f.send(.captureProgress(1))
        XCTAssertEqual(f.send(.accepted(labelIndex: 7, probability: 0.95)), .result(labelIndex: 7, probability: 0.95))
        XCTAssertEqual(f.send(.accepted(labelIndex: 1, probability: 0.9)), .result(labelIndex: 1, probability: 0.9))
        XCTAssertEqual(f.send(.resultShownLongEnough), .ready)
        XCTAssertEqual(f.send(.noConsensus), .uncertain)
    }

    func testManualModeSkipsFraming() {
        var f = RecognitionFlow(manualMode: true)
        f.send(.permissionGranted)
        XCTAssertEqual(f.send(.cameraStarted), .ready)
        XCTAssertEqual(f.send(.framingChanged(isReady: false)), .ready)
    }
}
