import XCTest
@testable import LisaCore

final class FramingTests: XCTestCase {
    private var g: FramingGuidance!
    override func setUpWithError() throws { g = try Fixtures.guidance() }

    private func issues(_ o: BodyObservation) -> [FramingIssue] {
        var e = FramingEvaluator(guidance: g)
        return e.evaluate(o)
    }

    func testMedianTrainingPoseHasNoIssues() {
        XCTAssertEqual(issues(Fixtures.centered(t: 0)), [])
    }

    func testDistance() {
        XCTAssertEqual(issues(Fixtures.centered(t: 0, scale: 1.5)).first, .tooClose)
        XCTAssertEqual(issues(Fixtures.centered(t: 0, scale: 0.6)).first, .tooFar)
    }

    /// En la imagen sin espejo, x pequeña = la persona está corrida a SU derecha → "a tu izquierda".
    func testHorizontalDirectionsUseSignerPerspective() {
        XCTAssertEqual(issues(Fixtures.centered(t: 0, dx: -0.12)).first, .moveLeft)
        XCTAssertEqual(issues(Fixtures.centered(t: 0, dx: 0.12)).first, .moveRight)
    }

    func testVertical() {
        XCTAssertEqual(issues(Fixtures.centered(t: 0, noseY: 0.10)).first, .raisePhone)
        XCTAssertEqual(issues(Fixtures.centered(t: 0, noseY: 0.50)).first, .lowerPhone)
    }

    func testHandsLightAndOrientation() {
        XCTAssertEqual(issues(Fixtures.centered(t: 0, hands: 0)), [.showHands])
        XCTAssertEqual(issues(Fixtures.centered(t: 0, luma: 0.05)).first, .lowLight)
        XCTAssertEqual(issues(BodyObservation(timestamp: 0)), [.noPerson])
    }

    /// Decisión del 15-dic: se permite vertical. La silueta vertical debe cumplir sus propios umbrales,
    /// y la horizontal no debe pasar como buena en vertical (y viceversa).
    func testPortraitIsAllowedAndUsesItsOwnThresholds() throws {
        XCTAssertTrue(g.orientation.allowPortrait)
        let ref = try Fixtures.contract().camera.framingReference
        let portrait = SilhouetteGeometry.portrait(g.portrait.geometry)
        let landscape = SilhouetteGeometry.landscape(ref)
        XCTAssertEqual(issues(portrait.idealObservation(t: 0, landscape: false)), [])
        XCTAssertEqual(issues(landscape.idealObservation(t: 0, landscape: true)), [])
        // Las medidas horizontales en una imagen vertical se ven lejanas.
        XCTAssertEqual(issues(landscape.idealObservation(t: 0, landscape: false)).first, .tooFar)
        // Las verticales en una imagen horizontal se ven demasiado cerca.
        XCTAssertEqual(issues(portrait.idealObservation(t: 0, landscape: true)).first, .tooClose)
    }

    func testPortraitGeometryKeepsLandscapeBodyProportions() throws {
        let ref = try Fixtures.contract().camera.framingReference
        let l = SilhouetteGeometry.landscape(ref), p = SilhouetteGeometry.portrait(g.portrait.geometry)
        // Proporciones en unidades reales: horizontal 16×9, vertical 9×16.
        let lNeck = (l.shoulderY - l.noseY) * 9 / (l.shoulderWidth * 16)
        let pNeck = (p.shoulderY - p.noseY) * 16 / (p.shoulderWidth * 9)
        XCTAssertEqual(lNeck, pNeck, accuracy: 0.05)
        let lTorso = (ref.hipsY[1] - l.shoulderY) * 9 / (l.shoulderWidth * 16)
        let pTorso = (p.hipsY - p.shoulderY) * 16 / (p.shoulderWidth * 9)
        XCTAssertEqual(lTorso, pTorso, accuracy: 0.05)
        // Las guías caben en sus propios umbrales.
        let pt = g.portrait.thresholds
        XCTAssert((pt.shoulderWidthX.min...pt.shoulderWidthX.max).contains(p.shoulderWidth))
        XCTAssert((pt.noseY.min...pt.noseY.max).contains(p.noseY))
    }

    /// Trasera: la persona aparece a la izquierda del cuadro → mover el celular a la izquierda.
    func testBackCameraMessagesTalkToTheOperator() {
        XCTAssertEqual(issues(Fixtures.centered(t: 0, dx: -0.12)).first, .moveLeft)
        XCTAssertEqual(g.message(for: .moveLeft, camera: .back), "Mueve el celular a la izquierda")
        XCTAssertEqual(g.message(for: .moveLeft, camera: .front), "Muévete un poco a tu izquierda")
        XCTAssertEqual(g.message(for: .noPerson), "Apunta a la persona que signa")
    }

    func testMissingShoulderAsksToCenter() {
        var o = Fixtures.centered(t: 0)
        o.leftShoulder = nil
        XCTAssertEqual(issues(o), [.centerFace])
    }

    func testMovingTorsoAsksToHoldSteady() {
        var e = FramingEvaluator(guidance: g)
        var last: [FramingIssue] = []
        for i in 0..<30 { // 0.5 unidades/s, oscilando dentro del rango permitido
            let dx = (i % 2 == 0 ? -0.0165 : 0.0165)
            last = e.evaluate(Fixtures.centered(t: Double(i) / 30, dx: dx))
        }
        XCTAssertEqual(last, [.holdSteady])
    }

    // MARK: Máquina de estados

    private func run(_ sm: inout FramingStateMachine, from t0: Double, seconds: Double,
                     _ make: (Double) -> BodyObservation) -> FramingState {
        var t = t0
        while t < t0 + seconds - 1e-9 { sm.update(make(t)); t += 1.0 / 30 }
        return sm.state
    }

    func testReadyAfterPointSevenSecondsStable() {
        var sm = FramingStateMachine(guidance: g)
        let s1 = run(&sm, from: 0, seconds: 0.6) { Fixtures.centered(t: $0) }
        guard case .stabilizing(let p) = s1 else { return XCTFail("esperaba stabilizing, fue \(s1)") }
        XCTAssertGreaterThan(p, 0.7)
        XCTAssertEqual(run(&sm, from: 0.6, seconds: 0.2) { Fixtures.centered(t: $0) }, .ready)
        XCTAssertEqual(sm.message, "Listo para signar")
    }

    func testBriefHandDropKeepsReadyButLongDropLeaves() {
        var sm = FramingStateMachine(guidance: g)
        _ = run(&sm, from: 0, seconds: 1.0) { Fixtures.centered(t: $0) }
        XCTAssertEqual(sm.state, .ready)
        XCTAssertEqual(run(&sm, from: 1.0, seconds: 0.2) { Fixtures.centered(t: $0, hands: 0) }, .ready)
        XCTAssertEqual(run(&sm, from: 1.2, seconds: 0.4) { Fixtures.centered(t: $0, hands: 0) }, .searching(issue: .showHands))
        XCTAssertEqual(sm.message, "Pide que muestre las manos", "cámara trasera por omisión")
        sm.camera = .front
        XCTAssertEqual(sm.message, "Muestra tus manos")
    }

    func testIssueFlickerIsDebounced() {
        var sm = FramingStateMachine(guidance: g)
        _ = run(&sm, from: 0, seconds: 0.5) { Fixtures.centered(t: $0, scale: 0.6) }
        XCTAssertEqual(sm.state, .searching(issue: .tooFar))
        // Un solo cuadro con otro problema no cambia el mensaje.
        sm.update(Fixtures.centered(t: 0.5, dx: 0.12))
        XCTAssertEqual(sm.state, .searching(issue: .tooFar))
    }

    func testNoPersonIsImmediate() {
        var sm = FramingStateMachine(guidance: g)
        _ = run(&sm, from: 0, seconds: 1.0) { Fixtures.centered(t: $0) }
        sm.update(BodyObservation(timestamp: 1.0))
        XCTAssertEqual(sm.state, .searching(issue: .noPerson))
    }
}
