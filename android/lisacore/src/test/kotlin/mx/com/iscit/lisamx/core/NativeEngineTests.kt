package mx.com.iscit.lisamx.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mx.com.iscit.lisamx.core.inference.EngineDescriptor
import mx.com.iscit.lisamx.core.inference.LSTMWeights
import mx.com.iscit.lisamx.core.inference.ModelInput
import mx.com.iscit.lisamx.core.inference.NativeLSTMEngine
import mx.com.iscit.lisamx.core.inference.NativeLSTMModel
import mx.com.iscit.lisamx.core.inference.WeightsException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Paridad del motor Kotlin contra Keras 2.13 (`ml/fixtures/v46_parity.json`). */
class NativeEngineTests {
    private fun v46() = Fixtures.weights("lstm_64_128_v46", Fixtures.contract().model.sha256)
    private val fx by lazy { Fixtures.json("ml/fixtures/v46_parity.json") }

    @Test fun matchesKerasElementByElement() {
        val model = NativeLSTMModel(v46())
        assertEquals(Fixtures.contract().model.sha256, fx["source_h5_sha256"]!!.jsonPrimitive.content)
        var worst = 0f
        for (c in fx["cases"]!!.jsonArray) {
            val o = c.jsonObject
            val probs = model.predict(Fixtures.floats(o["input"]!!))
            val keras = Fixtures.floats(o["keras_probabilities"]!!)
            assertEquals(150, probs.size)
            val d = Fixtures.maxAbsDiff(probs, keras)
            worst = maxOf(worst, d)
            assertTrue("${o["name"]}: diferencia $d", d < 1e-4f)
            assertEquals(Fixtures.argmax(keras), Fixtures.argmax(probs))
        }
        println("Máxima diferencia |Kotlin - Keras| v46 = $worst")
    }

    @Test fun realSequencesAreRecognizedWithContractLabels() {
        val model = NativeLSTMModel(v46())
        var hits = 0; var total = 0
        for (c in fx["cases"]!!.jsonArray) {
            val expected = c.jsonObject["expected_class"]?.jsonPrimitive?.intOrNull ?: continue
            total += 1
            if (Fixtures.argmax(model.predict(Fixtures.floats(c.jsonObject["input"]!!))) == expected) hits += 1
        }
        // Keras también acierta 11 de 12 en estas muestras.
        assertEquals(12, total)
        assertEquals(11, hits)
    }

    @Test fun rejectsTamperedWeights() {
        v46() // omite si faltan
        val dir = listOf("android/app/src/main/assets/model", "ios/App/Model").map { File(Fixtures.repoRoot, it) }
            .first { File(it, "lstm_64_128_v46.weights.json").exists() }
        val json = File(dir, "lstm_64_128_v46.weights.json").readText()
        for (bytes in listOf(ByteArray(16), ByteArray(189_502 * 4))) {
            try { LSTMWeights(json, bytes); fail("debió rechazar") } catch (_: WeightsException) {}
        }
        try { LSTMWeights(json, File(dir, "lstm_64_128_v46.weights.bin").readBytes(), "otro-modelo"); fail() } catch (_: WeightsException) {}
    }

    @Test fun engineLatency() = runTest {
        val engine = NativeLSTMEngine(v46())
        assertEquals(EngineDescriptor.Kind.NATIVE, engine.descriptor.kind)
        val input = ModelInput(Fixtures.floats(fx["cases"]!!.jsonArray[0].jsonObject["input"]!!))
        engine.warmUp()
        val out = engine.predict(input)
        assertEquals(0, out.top?.index)
        println("Latencia de una ventana (JVM): ${out.latencySeconds * 1000} ms")
    }
}
