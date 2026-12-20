package mx.com.iscit.lisamx.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import mx.com.iscit.lisamx.core.contract.LabelSet
import mx.com.iscit.lisamx.core.contract.ModelContract
import mx.com.iscit.lisamx.core.framing.BodyObservation
import mx.com.iscit.lisamx.core.framing.FramingGuidance
import mx.com.iscit.lisamx.core.framing.Joint
import mx.com.iscit.lisamx.core.inference.LSTMWeights
import org.junit.Assume.assumeTrue
import java.io.File

/** Lee los contratos reales (`contracts/`), los fixtures (`ml/fixtures/`) y, si están, los pesos privados. */
object Fixtures {
    val repoRoot: File = File(System.getProperty("lisa.repoRoot") ?: "../..").absoluteFile

    fun text(relative: String): String = File(repoRoot, relative).readText()

    fun contract(): ModelContract = ModelContract.load(text("contracts/model_contract.v1.json"))
    fun labels(): LabelSet = LabelSet.load(text("contracts/labels.v1.json"))
    fun guidance(): FramingGuidance = FramingGuidance.load(text("contracts/framing_guidance.v1.json"))

    fun json(relative: String): JsonObject = Json.parseToJsonElement(text(relative)) as JsonObject

    /** Pesos privados: primero los de la app Android, luego los de iOS. Si faltan, la prueba se omite. */
    fun weights(name: String, expectedSourceSha256: String? = null): LSTMWeights {
        val dirs = listOf("android/app/src/main/assets/model", "ios/App/Model").map { File(repoRoot, it) }
        val dir = dirs.firstOrNull { File(it, "$name.weights.bin").exists() }
        assumeTrue("Faltan los pesos privados $name (android/app/src/main/assets/model)", dir != null)
        return LSTMWeights(File(dir, "$name.weights.json").readText(), File(dir, "$name.weights.bin").readBytes(), expectedSourceSha256)
    }

    fun floats(e: JsonElement): FloatArray {
        val arr = e.jsonArray
        // Acepta [..] o [[..],[..]] (cuadros) y lo aplana.
        if (arr.isNotEmpty() && arr[0] is JsonArray) return arr.flatMap { row -> row.jsonArray.map { it.jsonPrimitive.float } }.toFloatArray()
        return FloatArray(arr.size) { arr[it].jsonPrimitive.float }
    }

    fun rows(e: JsonElement): List<FloatArray> = e.jsonArray.map { floats(it) }

    /** Persona bien encuadrada según la mediana p50 del contrato (imagen sin espejo). */
    fun centered(
        t: Double, hands: Int = 1, dx: Double = 0.0, scale: Double = 1.0,
        noseY: Double = 0.291, luma: Double? = 0.5, landscape: Boolean = true,
    ): BodyObservation {
        val cx = 0.511 + dx; val half = 0.091 * scale
        return BodyObservation(
            timestamp = t,
            nose = Joint(cx, noseY, 0.95),
            leftShoulder = Joint(cx + half, 0.474, 0.95),
            rightShoulder = Joint(cx - half, 0.47, 0.95),
            handsVisible = hands, meanLuma = luma, isLandscape = landscape,
        )
    }

    fun maxAbsDiff(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "tamaños ${a.size} vs ${b.size}" }
        var m = 0f
        for (i in a.indices) m = maxOf(m, kotlin.math.abs(a[i] - b[i]))
        return m
    }

    fun argmax(p: FloatArray): Int = p.indices.maxBy { p[it] }
}
