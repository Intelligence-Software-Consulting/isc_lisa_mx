package mx.com.iscit.lisamx.core

import mx.com.iscit.lisamx.core.framing.BodyObservation
import mx.com.iscit.lisamx.core.framing.CameraPosition
import mx.com.iscit.lisamx.core.framing.FramingEvaluator
import mx.com.iscit.lisamx.core.framing.FramingIssue
import mx.com.iscit.lisamx.core.framing.FramingState
import mx.com.iscit.lisamx.core.framing.FramingStateMachine
import mx.com.iscit.lisamx.core.framing.SilhouetteGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FramingTests {
    private val g = Fixtures.guidance()
    private fun issues(o: BodyObservation) = FramingEvaluator(g).evaluate(o)

    @Test fun medianTrainingPoseHasNoIssues() = assertEquals(emptyList<FramingIssue>(), issues(Fixtures.centered(0.0)))

    @Test fun distance() {
        assertEquals(FramingIssue.TOO_CLOSE, issues(Fixtures.centered(0.0, scale = 1.5)).first())
        assertEquals(FramingIssue.TOO_FAR, issues(Fixtures.centered(0.0, scale = 0.6)).first())
    }

    @Test fun horizontalDirections() {
        assertEquals(FramingIssue.MOVE_LEFT, issues(Fixtures.centered(0.0, dx = -0.12)).first())
        assertEquals(FramingIssue.MOVE_RIGHT, issues(Fixtures.centered(0.0, dx = 0.12)).first())
    }

    @Test fun vertical() {
        assertEquals(FramingIssue.RAISE_PHONE, issues(Fixtures.centered(0.0, noseY = 0.10)).first())
        assertEquals(FramingIssue.LOWER_PHONE, issues(Fixtures.centered(0.0, noseY = 0.50)).first())
    }

    @Test fun handsLightAndOrientation() {
        assertEquals(listOf(FramingIssue.SHOW_HANDS), issues(Fixtures.centered(0.0, hands = 0)))
        assertEquals(FramingIssue.LOW_LIGHT, issues(Fixtures.centered(0.0, luma = 0.05)).first())
        assertEquals(listOf(FramingIssue.NO_PERSON), issues(BodyObservation(0.0)))
    }

    @Test fun portraitUsesItsOwnThresholds() {
        val ref = Fixtures.contract().camera.framingReference
        val portrait = SilhouetteGeometry.portrait(g.portrait.geometry)
        val landscape = SilhouetteGeometry.landscape(ref)
        assertEquals(emptyList<FramingIssue>(), issues(portrait.idealObservation(0.0, landscape = false)))
        assertEquals(emptyList<FramingIssue>(), issues(landscape.idealObservation(0.0, landscape = true)))
        assertEquals(FramingIssue.TOO_FAR, issues(landscape.idealObservation(0.0, landscape = false)).first())
        assertEquals(FramingIssue.TOO_CLOSE, issues(portrait.idealObservation(0.0, landscape = true)).first())
    }

    @Test fun backCameraMessagesTalkToTheOperator() {
        assertEquals("Mueve el celular a la izquierda", g.message(FramingIssue.MOVE_LEFT, CameraPosition.BACK))
        assertEquals("Muévete un poco a tu izquierda", g.message(FramingIssue.MOVE_LEFT, CameraPosition.FRONT))
    }

    @Test fun missingShoulderAsksToCenter() =
        assertEquals(listOf(FramingIssue.CENTER_FACE), issues(Fixtures.centered(0.0).copy(leftShoulder = null)))

    @Test fun movingTorsoAsksToHoldSteady() {
        val e = FramingEvaluator(g)
        var last = emptyList<FramingIssue>()
        for (i in 0 until 30) last = e.evaluate(Fixtures.centered(i / 30.0, dx = if (i % 2 == 0) -0.0165 else 0.0165))
        assertEquals(listOf(FramingIssue.HOLD_STEADY), last)
    }

    private fun run(sm: FramingStateMachine, t0: Double, seconds: Double, make: (Double) -> BodyObservation): FramingState {
        var t = t0
        while (t < t0 + seconds - 1e-9) { sm.update(make(t)); t += 1.0 / 30 }
        return sm.state
    }

    @Test fun readyAfterPointSevenSecondsStable() {
        val sm = FramingStateMachine(g)
        val s1 = run(sm, 0.0, 0.6) { Fixtures.centered(it) }
        assertTrue("esperaba stabilizing, fue $s1", s1 is FramingState.Stabilizing && s1.progress > 0.7)
        assertEquals(FramingState.Ready, run(sm, 0.6, 0.2) { Fixtures.centered(it) })
        assertEquals("Listo para signar", sm.message)
    }

    @Test fun briefHandDropKeepsReadyButLongDropLeaves() {
        val sm = FramingStateMachine(g)
        run(sm, 0.0, 1.0) { Fixtures.centered(it) }
        assertEquals(FramingState.Ready, sm.state)
        assertEquals(FramingState.Ready, run(sm, 1.0, 0.2) { Fixtures.centered(it, hands = 0) })
        assertEquals(FramingState.Searching(FramingIssue.SHOW_HANDS), run(sm, 1.2, 0.4) { Fixtures.centered(it, hands = 0) })
        assertEquals("Pide que muestre las manos", sm.message)
        sm.camera = CameraPosition.FRONT
        assertEquals("Muestra tus manos", sm.message)
    }

    @Test fun issueFlickerIsDebounced() {
        val sm = FramingStateMachine(g)
        run(sm, 0.0, 0.5) { Fixtures.centered(it, scale = 0.6) }
        assertEquals(FramingState.Searching(FramingIssue.TOO_FAR), sm.state)
        sm.update(Fixtures.centered(0.5, dx = 0.12))
        assertEquals(FramingState.Searching(FramingIssue.TOO_FAR), sm.state)
    }

    @Test fun noPersonIsImmediate() {
        val sm = FramingStateMachine(g)
        run(sm, 0.0, 1.0) { Fixtures.centered(it) }
        sm.update(BodyObservation(1.0))
        assertEquals(FramingState.Searching(FramingIssue.NO_PERSON), sm.state)
    }
}
