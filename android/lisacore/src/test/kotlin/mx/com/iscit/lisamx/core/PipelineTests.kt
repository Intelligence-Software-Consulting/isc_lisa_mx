package mx.com.iscit.lisamx.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mx.com.iscit.lisamx.core.inference.DecisionPolicy
import mx.com.iscit.lisamx.core.inference.EngineDescriptor
import mx.com.iscit.lisamx.core.inference.HolisticConversion
import mx.com.iscit.lisamx.core.inference.KeypointFrame
import mx.com.iscit.lisamx.core.inference.Landmark3D
import mx.com.iscit.lisamx.core.inference.ModelInput
import mx.com.iscit.lisamx.core.inference.ModelOutput
import mx.com.iscit.lisamx.core.inference.NativeLSTMEngine
import mx.com.iscit.lisamx.core.inference.PoseLandmark
import mx.com.iscit.lisamx.core.inference.SimulatedInferenceEngine
import mx.com.iscit.lisamx.core.recognition.RecognitionPipeline
import mx.com.iscit.lisamx.core.recognition.SigningActivityGate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** De punta a punta sin cámara: secuencias reales → conversión → ventana → motor → votación. */
class PipelineTests {
    private fun frames(rows: List<FloatArray>, t0: Double): List<KeypointFrame> = rows.mapIndexed { i, r ->
        val pose = (0 until 25).map { j -> PoseLandmark(r[j * 4], r[j * 4 + 1], r[j * 4 + 2], r[j * 4 + 3]) } +
            List(8) { PoseLandmark(0f, 0f, 0f, 0f) }
        fun hand(o: Int): List<Landmark3D>? {
            if ((o until o + 63).none { r[it] != 0f }) return null
            return (0 until 21).map { Landmark3D(r[o + it * 3], r[o + it * 3 + 1], r[o + it * 3 + 2]) }
        }
        val poseOrNull = if ((0 until 100).any { r[it] != 0f }) pose else null
        HolisticConversion.convert(poseOrNull, hand(100), hand(163), t0 + i / 30.0, true, 0.5).frame
    }

    private val v46fx by lazy { Fixtures.json("ml/fixtures/v46_parity.json") }
    private fun caseRows(i: Int) = Fixtures.rows(v46fx["cases"]!!.jsonArray[i].jsonObject["input"]!!)

    @Test fun conversionRebuildsTheTrainingVectorExactly() {
        for (i in 0 until 12) {
            val rows = caseRows(i)
            frames(rows, 0.0).zip(rows).forEach { (f, row) -> assertArrayEquals(row, f.values, 0f) }
        }
    }

    @Test fun observationUsesPoseShouldersAndHandCount() {
        val pose = MutableList(33) { PoseLandmark(0.5f, 0.5f, 0f, 0.9f) }
        pose[11] = PoseLandmark(0.6f, 0.47f, 0f, 0.99f)
        pose[12] = PoseLandmark(0.42f, 0.47f, 0f, 0.98f)
        val hand = List(21) { Landmark3D(0.3f, 0.6f, 0f) }
        val r = HolisticConversion.convert(pose, null, hand, 1.0, true, null)
        assertTrue(r.frame.isAdmissible)
        assertEquals(1, r.observation.handsVisible)
        assertEquals(0.6, r.observation.leftShoulder!!.x, 1e-6)
        assertEquals(0.42, r.observation.rightShoulder!!.x, 1e-6)
    }

    @Test fun realSignIsAcceptedThroughVoting() = runTest {
        val engine = NativeLSTMEngine(Fixtures.weights("lstm_64_128_v46"))
        val pipeline = RecognitionPipeline(Fixtures.contract())
        // "yo" (clase 7) seguida de "si" (clase 1), como una persona signando dos palabras.
        val stream = frames(caseRows(2), 0.0) + frames(caseRows(2), 1.0) + frames(caseRows(1), 2.0) + frames(caseRows(1), 3.0)
        val accepted = mutableListOf<Int>()
        for (f in stream) {
            val a = pipeline.ingest(f)
            if (a is RecognitionPipeline.FrameAction.Infer) {
                val d = pipeline.handle(engine.predict(a.input))
                if (d is RecognitionPipeline.Decision.Accepted) accepted += d.index
            }
        }
        assertEquals(7, accepted.firstOrNull())
        assertTrue("debería llegar a aceptar 'si': $accepted", 1 in accepted)
    }

    @Test fun flatOutputsEndInUncertain() {
        val p = RecognitionPipeline(Fixtures.contract(), uncertainAfterPredictions = 5)
        val flat = ModelOutput(FloatArray(150) { 1f / 150 }, 0.0)
        val results = (0 until 7).map { p.handle(flat) }
        assertEquals("se avisa una sola vez", 1, results.count { it == RecognitionPipeline.Decision.Uncertain })
        assertEquals(RecognitionPipeline.Decision.Uncertain, results[4])
    }

    // Regla de actividad (SigningActivityGate)

    private val raw by lazy { Fixtures.json("ml/fixtures/v46_sequences_raw.json")["sequences"]!!.jsonArray }

    @Test fun allTrainingWindowsPassTheActivityGate() {
        val gate = SigningActivityGate()
        for (s in raw) {
            val rows = Fixtures.rows(s.jsonObject["frames"]!!)
            assertTrue(s.jsonObject["label"]!!.jsonPrimitive.content,
                gate.isSigning(rows.flatMap { it.toList() }.toFloatArray(), rows.size, 9f / 16f))
        }
    }

    @Test fun parityWindowsPassTheActivityGate() {
        val fx = Fixtures.json("ml/fixtures/v2norm_parity.json")
        for (c in fx["cases"]!!.jsonArray) {
            assertTrue(SigningActivityGate().isSigning(Fixtures.floats(c.jsonObject["raw"]!!), 30, 9f / 16f))
        }
    }

    @Test fun handsRestingAtHipsAreIdle() {
        val rows = Fixtures.rows(raw[0].jsonObject["frames"]!!).map { it.copyOf() }
        for (f in rows) for (o in intArrayOf(100, 163)) {
            if (f[o] != 0f || f[o + 1] != 0f) for (j in 0 until 21) f[o + j * 3 + 1] = 0.93f
        }
        assertFalse(SigningActivityGate().isSigning(rows.flatMap { it.toList() }.toFloatArray(), rows.size, 9f / 16f))
    }
}

class DecisionPolicyTests {
    private fun out(i: Int, p: Float, n: Int = 150) = ModelOutput(FloatArray(n) { if (it == i) p else (1 - p) / (n - 1) }, 0.0)

    /** 7 ventanas seguidas (0.47 s) con p ≥ 0.9 → se acepta una vez. */
    @Test fun acceptsAfterStableRun() {
        val d = DecisionPolicy()
        for (k in 0 until 6) assertEquals(DecisionPolicy.Outcome.Pending, d.ingest(out(7, 0.95f), k / 15.0))
        assertEquals(DecisionPolicy.Outcome.Accepted(7, 0.95f), d.ingest(out(7, 0.95f), 6 / 15.0))
        assertEquals("una sola vez por racha", DecisionPolicy.Outcome.Pending, d.ingest(out(7, 0.95f), 7 / 15.0))
        assertEquals(listOf(7), d.tokens)
    }

    /** Una transición segura pero corta (≤0.35 s) no se acepta: era la causa de las palabras «previas». */
    @Test fun shortConfidentRunIsIgnored() {
        val d = DecisionPolicy()
        for (k in 0 until 5) assertEquals(DecisionPolicy.Outcome.Pending, d.ingest(out(3, 0.99f), k / 15.0))
        for (k in 5 until 15) d.ingest(out(9, 0.99f), k / 15.0)
        assertEquals(listOf(9), d.tokens)
    }

    @Test fun rejectsLowConfidence() {
        val d = DecisionPolicy()
        for (k in 0 until 20) assertEquals(DecisionPolicy.Outcome.Pending, d.ingest(out(3, 0.85f), k / 15.0))
        assertTrue(d.tokens.isEmpty())
        assertEquals("hubo intento pero nada seguro", DecisionPolicy.Outcome.Uncertain, d.endEpisode())
    }

    @Test fun runMustBeConsecutive() {
        val d = DecisionPolicy()
        for (k in 0 until 12) d.ingest(out(2, if (k % 4 == 3) 0.5f else 0.95f), k / 15.0)
        assertTrue(d.tokens.isEmpty())
    }

    @Test fun episodeEndPicksClearWinner() {
        val d = DecisionPolicy()
        listOf(4, 4, 4, 1, 4, 4, 1, 4).forEachIndexed { k, c -> d.ingest(out(c, 0.95f), k / 15.0) }
        assertEquals(4, (d.endEpisode() as DecisionPolicy.Outcome.Accepted).index)
        assertEquals("el episodio ya se cerró", DecisionPolicy.Outcome.Pending, d.endEpisode())
    }

    @Test fun episodeEndWithoutClearWinnerIsUncertain() {
        val d = DecisionPolicy()
        listOf(4, 1, 4, 1, 4, 1).forEachIndexed { k, c -> d.ingest(out(c, 0.95f), k / 15.0) }
        assertEquals(DecisionPolicy.Outcome.Uncertain, d.endEpisode())
    }

    @Test fun doesNotRepeatConsecutiveWordsAndKeepsFive() {
        val d = DecisionPolicy()
        for (i in listOf(0, 0, 1, 2, 3, 4, 5, 6)) {
            for (k in 0 until 8) d.ingest(out(i, 0.95f), k / 15.0)
            d.reset()
        }
        assertEquals(listOf(2, 3, 4, 5, 6), d.tokens)
    }

    @Test fun contractThresholdIsNinety() {
        val d = DecisionPolicy(Fixtures.contract())
        for (k in 0 until 10) assertEquals(DecisionPolicy.Outcome.Pending, d.ingest(out(4, 0.85f), k / 15.0))
    }

    @Test fun simulatedEngineIsFlaggedAndScripted() = runTest {
        val e = SimulatedInferenceEngine(script = listOf(4, null), callsPerScriptItem = 2)
        assertEquals(EngineDescriptor.Kind.SIMULATED, e.descriptor.kind)
        val input = ModelInput(FloatArray(30 * 226))
        assertEquals(4, e.predict(input).top?.index)
        assertEquals(4, e.predict(input).top?.index)
        assertTrue("salida incierta", e.predict(input).top!!.probability < 0.1f)
    }
}
