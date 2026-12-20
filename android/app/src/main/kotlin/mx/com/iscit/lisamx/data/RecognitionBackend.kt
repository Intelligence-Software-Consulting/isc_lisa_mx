package mx.com.iscit.lisamx.data

import android.content.Context
import mx.com.iscit.lisamx.core.inference.InferenceEngine
import mx.com.iscit.lisamx.core.inference.LSTMWeights
import mx.com.iscit.lisamx.core.inference.NativeLSTMEngine
import mx.com.iscit.lisamx.core.inference.SimulatedInferenceEngine
import mx.com.iscit.lisamx.platform.detection.FrameAnalyzer
import mx.com.iscit.lisamx.platform.detection.HolisticExtractor
import mx.com.iscit.lisamx.platform.detection.NoDetectorAnalyzer

/**
 * Qué detector y qué motor usa la cámara.
 * Real: MediaPipe Holistic (226 valores) + LSTM nativa (v2norm por defecto).
 * Si falta algún modelo privado, cae a SIMULACIÓN y la pantalla lo marca.
 */
class RecognitionBackend(
    val analyzer: FrameAnalyzer,
    val engine: InferenceEngine,
    val isReal: Boolean,
    val simulatedReason: String?,
    val modelId: String?,
) {
    companion object {
        private fun hasAsset(context: Context, name: String) =
            runCatching { context.assets.list("model")?.contains(name) == true }.getOrDefault(false)

        fun loadWeights(context: Context, contracts: ContractStore, choice: RecognitionModelChoice): LSTMWeights {
            val json = context.assets.open("model/${choice.weightsName}.json").use { it.readBytes().decodeToString() }
            val bin = context.assets.open("model/${choice.weightsName}.bin").use { it.readBytes() }
            // v46 se verifica contra el SHA del contrato; v2, por el preprocesamiento declarado.
            val w = LSTMWeights(json, bin, if (choice == RecognitionModelChoice.V46) contracts.model.model.sha256 else null)
            if (choice == RecognitionModelChoice.V2NORM && w.manifest.preprocessing != "window_norm_v2") {
                throw IllegalStateException("el manifiesto v2 no declara window_norm_v2")
            }
            return w
        }

        /** Crea MediaPipe y el motor. Llamar fuera del hilo principal (carga ~1 MB y el .task). */
        fun make(context: Context, contracts: ContractStore, choice: RecognitionModelChoice): RecognitionBackend {
            val reasons = mutableListOf<String>()
            var engine: InferenceEngine? = null
            var modelId: String? = null
            if (hasAsset(context, "${choice.weightsName}.bin") && hasAsset(context, "${choice.weightsName}.json")) {
                try {
                    val w = loadWeights(context, contracts, choice)
                    modelId = w.manifest.modelId
                    engine = NativeLSTMEngine(w)
                } catch (e: Exception) {
                    reasons += "Los pesos empaquetados no coinciden con el contrato (${e.message})."
                }
            } else reasons += "Faltan los pesos ${choice.weightsName} en app/src/main/assets/model."

            var extractor: FrameAnalyzer? = null
            if (HolisticExtractor.isAvailable(context)) {
                try { extractor = HolisticExtractor(context, contracts.model.landmarker.mobileOptions) }
                catch (e: Throwable) { reasons += "No se pudo iniciar MediaPipe Holistic (${e.message})." }
            } else reasons += "Falta holistic_landmarker.task en app/src/main/assets/model."

            if (engine != null && extractor != null) return RecognitionBackend(extractor, engine, true, null, modelId)
            return RecognitionBackend(extractor ?: NoDetectorAnalyzer(), SimulatedInferenceEngine(contracts.labels.count),
                false, reasons.joinToString(" "), null)
        }

        /** Diagnóstico barato (sin crear MediaPipe) para Configuración y Acerca de. */
        fun status(context: Context, choice: RecognitionModelChoice): Pair<Boolean, String> {
            val hasWeights = hasAsset(context, "${choice.weightsName}.bin")
            val hasHolistic = HolisticExtractor.isAvailable(context)
            return when {
                hasWeights && hasHolistic -> true to "Real: MediaPipe Holistic + ${choice.detail} en el dispositivo"
                !hasWeights -> false to "Simulado: faltan los pesos del modelo"
                else -> false to "Simulado: falta el modelo de MediaPipe"
            }
        }

        fun bundledModelId(context: Context, choice: RecognitionModelChoice): String? = runCatching {
            val json = context.assets.open("model/${choice.weightsName}.json").use { it.readBytes().decodeToString() }
            Regex("\"model_id\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1)
        }.getOrNull()
    }
}
