package mx.com.iscit.lisamx.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mx.com.iscit.lisamx.core.inference.ModelInput
import mx.com.iscit.lisamx.core.inference.NativeLSTMEngine
import mx.com.iscit.lisamx.core.inference.WindowNormalization
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Paridad de la normalización v2 y del modelo re-entrenado contra Python/Keras (`ml/fixtures/v2norm_parity.json`). */
class WindowNormalizationTests {
    private val fx by lazy { Fixtures.json("ml/fixtures/v2norm_parity.json") }
    private val aspect get() = fx["aspect"]!!.jsonPrimitive.float

    @Test fun normalizationMatchesPython() {
        var worst = 0f
        for ((i, c) in fx["cases"]!!.jsonArray.withIndex()) {
            val out = WindowNormalization.apply(WindowNormalization.Kind.V2, Fixtures.floats(c.jsonObject["raw"]!!), aspect)
            val d = Fixtures.maxAbsDiff(out, Fixtures.floats(c.jsonObject["normalized"]!!))
            worst = maxOf(worst, d)
            assertTrue("caso $i: $d", d < 1e-5f)
        }
        println("Máxima diferencia normalización |Kotlin - Python| = $worst")
    }

    @Test fun noneLeavesInputUntouched() {
        val raw = Fixtures.floats(fx["cases"]!!.jsonArray[0].jsonObject["raw"]!!)
        assertArrayEquals(raw, WindowNormalization.apply(WindowNormalization.Kind.NONE, raw, 9f / 16f), 0f)
        assertEquals(WindowNormalization.Kind.NONE, WindowNormalization.Kind.fromManifest(null))
        assertEquals(WindowNormalization.Kind.V2, WindowNormalization.Kind.fromManifest("window_norm_v2"))
    }

    @Test fun medianIsLikeNumpy() {
        assertEquals(2f, WindowNormalization.median(listOf(3f, 1f, 2f)), 0f)
        assertEquals(2.5f, WindowNormalization.median(listOf(4f, 1f, 2f, 3f)), 0f)
    }

    @Test fun retrainedModelEndToEndMatchesKeras() = runTest {
        val w = Fixtures.weights("lstm_64_128_v2norm")
        assertEquals("window_norm_v2", w.manifest.preprocessing)
        assertEquals(fx["weights_sha256"]!!.jsonPrimitive.content, w.manifest.weightsSha256)
        val engine = NativeLSTMEngine(w)
        var worst = 0f
        for (c in fx["cases"]!!.jsonArray) {
            val out = engine.predict(ModelInput(Fixtures.floats(c.jsonObject["raw"]!!), imageAspect = aspect))
            val d = Fixtures.maxAbsDiff(out.probabilities, Fixtures.floats(c.jsonObject["probabilities"]!!))
            worst = maxOf(worst, d)
            assertTrue("diferencia $d", d < 1e-5f)
        }
        println("Máxima diferencia modelo v2 |Kotlin - Keras| = $worst")
    }
}
