package mx.com.iscit.lisamx.core

import mx.com.iscit.lisamx.core.inference.InferenceException
import mx.com.iscit.lisamx.core.inference.KeypointException
import mx.com.iscit.lisamx.core.inference.KeypointFrame
import mx.com.iscit.lisamx.core.inference.Landmark3D
import mx.com.iscit.lisamx.core.inference.ModelInput
import mx.com.iscit.lisamx.core.inference.PoseLandmark
import mx.com.iscit.lisamx.core.inference.SequenceWindow
import mx.com.iscit.lisamx.core.inference.SequenceWindow.PushResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeypointTests {
    private fun pose(base: Float) = (0 until 33).map { PoseLandmark(base + it, base + it + 0.1f, base + it + 0.2f, 0.9f) }
    private fun hand(base: Float) = (0 until 21).map { Landmark3D(base + it, base + it + 0.1f, base + it + 0.2f) }

    @Test fun layoutIsPoseLeftRight() {
        val f = KeypointFrame(pose(0f), hand(1000f), hand(2000f), 0.0)
        assertEquals(226, f.values.size)
        assertEquals(0f, f.values[0]); assertEquals(0.9f, f.values[3])
        assertEquals(24f, f.values[96]) // pose 24 x (se descartan 25–32)
        assertEquals(1000f, f.values[100]); assertEquals(1020.2f, f.values[162], 1e-3f)
        assertEquals(2000f, f.values[163]); assertEquals(2020.2f, f.values[225], 1e-3f)
    }

    @Test fun missingBlocksAreZeroAndAdmission() {
        val onlyPose = KeypointFrame(pose(1f), null, null, 0.0)
        assertTrue((100 until 226).all { onlyPose.values[it] == 0f })
        assertFalse(onlyPose.isAdmissible)
        val poseRight = KeypointFrame(pose(1f), null, hand(5f), 0.0)
        assertTrue(poseRight.isAdmissible)
        assertTrue((100 until 163).all { poseRight.values[it] == 0f })
        assertFalse(KeypointFrame(null, hand(5f), null, 0.0).isAdmissible)
    }

    @Test(expected = KeypointException::class) fun wrongHandCountThrows() {
        KeypointFrame(null, hand(0f).take(20), null, 0.0)
    }

    @Test fun windowIsOldestFirstAndStride() {
        val w = SequenceWindow(capacity = 30, stride = 2)
        val emits = mutableListOf<Int>()
        for (i in 0 until 40) if (w.push(KeypointFrame(pose(i.toFloat()), null, hand(0f), i.toDouble())) == PushResult.READY_FOR_INFERENCE) emits += i
        assertEquals(listOf(29, 31, 33, 35, 37, 39), emits)
        val t = w.tensor()!!
        assertEquals(30 * 226, t.size)
        assertEquals("el primero es el más antiguo", 10f, t[0])
        assertEquals("el último es el más reciente", 39f, t[29 * 226])
    }

    @Test fun rejectedFramesAreNotPaddedAndLongAbsenceResets() {
        val w = SequenceWindow(capacity = 30, stride = 2, resetAfterNoHands = 15, resetAfterNoPose = 15)
        for (i in 0 until 10) w.push(KeypointFrame(pose(i.toFloat()), hand(0f), null, 0.0))
        assertEquals(10, w.count)
        repeat(14) { assertEquals(PushResult.REJECTED, w.push(KeypointFrame(pose(0f), null, null, 0.0))) }
        assertEquals(10, w.count)
        assertEquals(PushResult.RESET, w.push(KeypointFrame(pose(0f), null, null, 0.0)))
        assertEquals(0, w.count)
    }

    @Test(expected = InferenceException::class) fun modelInputShape() { ModelInput(floatArrayOf(0f, 1f)) }

    // Remuestreo

    private fun frame(marker: Float, t: Double) =
        KeypointFrame(List(33) { PoseLandmark(marker, 0.5f, 0f, 1f) }, null, List(21) { Landmark3D(0.3f, 0.6f, 0f) }, t)

    @Test fun at30FpsResamplingKeepsTheSameFrames() {
        val a = SequenceWindow(resampleFps = null); val b = SequenceWindow(resampleFps = 30.0)
        for (i in 0 until 40) { val f = frame(i / 100f, i / 30.0); a.push(f); b.push(f) }
        assertArrayEquals(a.tensor(), b.tensor(), 0f)
    }

    @Test fun at15FpsWindowCoversOneSecond() {
        val w = SequenceWindow(resampleFps = 30.0)
        var firstReady: Int? = null
        for (i in 0 until 40) if (w.push(frame(i / 100f, i / 15.0)) == PushResult.READY_FOR_INFERENCE && firstReady == null) firstReady = i
        assertEquals(15, firstReady)
        val sel = w.selectedFrames()
        assertEquals(30, sel.size)
        assertEquals(29.0 / 30.0, sel.last().timestamp - sel.first().timestamp, 1.0 / 15.0 + 1e-9)
        assertEquals(sel.map { it.timestamp }.sorted(), sel.map { it.timestamp })
    }
}
