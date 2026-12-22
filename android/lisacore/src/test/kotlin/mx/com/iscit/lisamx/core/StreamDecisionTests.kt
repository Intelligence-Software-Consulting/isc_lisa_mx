package mx.com.iscit.lisamx.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mx.com.iscit.lisamx.core.inference.HolisticConversion
import mx.com.iscit.lisamx.core.inference.Landmark3D
import mx.com.iscit.lisamx.core.inference.NativeLSTMEngine
import mx.com.iscit.lisamx.core.inference.PoseLandmark
import mx.com.iscit.lisamx.core.recognition.RecognitionPipeline
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Flujo continuo simulado con señas reales del entrenamiento (22-dic-2026), igual que iOS
 * `StreamDecisionTests`: reposo → subir manos → seña → bajar manos → reposo. Las transiciones son las
 * que antes producían palabras «previas» falsas.
 */
class StreamDecisionTests {
    private fun restify(f: FloatArray, depth: Float = 1.5f): FloatArray {
        val r = f.copyOf()
        val sw = abs(f[44] - f[48]) * 16f / 9f
        val shY = (f[45] + f[49]) / 2
        for (o in intArrayOf(100, 163)) if (f[o] != 0f || f[o + 1] != 0f) {
            val dy = (shY + depth * sw) - f[o + 1]
            for (j in 0 until 21) r[o + j * 3 + 1] += dy
        }
        return r
    }

    private fun lerp(a: FloatArray, b: FloatArray, t: Float) = FloatArray(a.size) {
        val x = a[it]; val y = b[it]
        if (x == 0f || y == 0f) (if (t < 0.5f) x else y) else x + (y - x) * t
    }

    private fun stream(frames: List<FloatArray>, restN: Int = 45, trans: Int = 8): List<FloatArray> {
        val r0 = restify(frames.first()); val r1 = restify(frames.last())
        val s = MutableList(restN) { r0 }
        for (k in 1..trans) s += lerp(r0, frames.first(), k / (trans + 1f))
        s += frames
        for (k in 1..trans) s += lerp(frames.last(), r1, k / (trans + 1f))
        repeat(restN) { s += r1 }
        return s
    }

    private suspend fun run(rows: List<FloatArray>, engine: NativeLSTMEngine, labels: List<String>): List<String> {
        val p = RecognitionPipeline(Fixtures.contract())
        val acc = mutableListOf<String>()
        fun note(d: RecognitionPipeline.Decision) {
            when (d) {
                is RecognitionPipeline.Decision.Accepted -> acc += labels[d.index]
                RecognitionPipeline.Decision.Uncertain -> acc += "?"
                else -> Unit
            }
        }
        rows.forEachIndexed { i, r ->
            val pose = (0 until 25).map { j -> PoseLandmark(r[j * 4], r[j * 4 + 1], r[j * 4 + 2], r[j * 4 + 3]) } +
                List(8) { PoseLandmark(0f, 0f, 0f, 0f) }
            fun hand(o: Int): List<Landmark3D>? =
                if ((o until o + 63).none { r[it] != 0f }) null
                else (0 until 21).map { Landmark3D(r[o + it * 3], r[o + it * 3 + 1], r[o + it * 3 + 2]) }
            val f = HolisticConversion.convert(pose, hand(100), hand(163), i / 30.0, true, 0.5).frame
            when (val a = p.ingest(f)) {
                is RecognitionPipeline.FrameAction.Infer -> note(p.handle(engine.predict(a.input)))
                is RecognitionPipeline.FrameAction.EpisodeEnded -> note(a.decision)
                is RecognitionPipeline.FrameAction.Reset -> note(a.decision)
                RecognitionPipeline.FrameAction.None -> Unit
            }
        }
        return acc
    }

    @Test fun oneWordPerSignWithoutPreviousWords() = runTest {
        val engine = NativeLSTMEngine(Fixtures.weights("lstm_64_128_v2norm"))
        val labels = Fixtures.labels().labels.map { it.id }
        val seqs = Fixtures.json("ml/fixtures/v46_sequences_raw.json")["sequences"]!!.jsonArray.map {
            it.jsonObject["label"]!!.jsonPrimitive.content to Fixtures.rows(it.jsonObject["frames"]!!)
        }
        var ok = 0
        for ((label, frames) in seqs) {
            val acc = run(stream(frames), engine, labels)
            println("SIM $label -> $acc")
            if (acc == listOf(label)) ok++
        }
        assertTrue("cada seña aislada debe dar una sola palabra, la correcta ($ok/${seqs.size})", ok >= seqs.size - 1)
        for (k in 0 until seqs.size - 1) {
            val a = seqs[k].second; val b = seqs[k + 1].second
            val mid = (1..8).map { lerp(a.last(), b.first(), it / 9f) }
            val acc = run(stream(a + mid + b), engine, labels)
            println("SIM2 ${seqs[k].first}+${seqs[k + 1].first} -> $acc")
            assertTrue("solo deben salir las dos palabras signadas: $acc", acc.all { it == seqs[k].first || it == seqs[k + 1].first })
        }
    }
}
