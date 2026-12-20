package mx.com.iscit.lisamx.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import mx.com.iscit.lisamx.core.framing.CameraPosition

/** Modelos que la app puede empaquetar en assets/model. */
enum class RecognitionModelChoice(val raw: String, val weightsName: String, val title: String, val detail: String) {
    V46("v46", "lstm_64_128_v46.weights", "v46 · original (solo horizontal)", "LSTM 64-128 v46 (contrato)"),
    V2NORM("v2norm", "lstm_64_128_v2norm.weights", "v2 · recomendado", "LSTM 64-128 re-entrenado con normalización corporal");

    /** v46 usa coordenadas de imagen sin normalizar: en vertical no se parece al entrenamiento. */
    val requiresLandscape: Boolean get() = this == V46

    companion object {
        /** Predeterminado desde el 17-dic: v2 tolera distancia, orientación y personas distintas. */
        val DEFAULT = V2NORM
        fun from(raw: String?) = entries.firstOrNull { it.raw == raw } ?: DEFAULT
    }
}

/** Preferencias locales, observables desde Compose. La única cuenta es la opcional de «Contribuir». */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("lisa_settings", Context.MODE_PRIVATE)

    private fun bool(key: String, default: Boolean) = mutableStateOf(prefs.getBoolean(key, default))
    private fun str(key: String, default: String) = mutableStateOf(prefs.getString(key, default) ?: default)

    private val _onboardingDone = bool("onboardingDone", false)
    private val _mirrorPreview = bool("mirrorPreview", true)
    private val _showSilhouette = bool("showSilhouette", true)
    private val _manualMode = bool("manualMode", false)
    private val _haptics = bool("haptics", true)
    private val _showDiagnostics = bool("showDiagnostics", false)
    private val _askFeedback = bool("askFeedback", true)
    private val _camera = str("cameraPosition", CameraPosition.BACK.raw)
    // Clave nueva (igual que iOS) para que todos arranquen con v2.
    private val _model = str("recognitionModel.v2default", RecognitionModelChoice.DEFAULT.raw)

    var onboardingDone: Boolean
        get() = _onboardingDone.value
        set(v) { _onboardingDone.value = v; prefs.edit().putBoolean("onboardingDone", v).apply() }
    var mirrorPreview: Boolean
        get() = _mirrorPreview.value
        set(v) { _mirrorPreview.value = v; prefs.edit().putBoolean("mirrorPreview", v).apply() }
    var showSilhouette: Boolean
        get() = _showSilhouette.value
        set(v) { _showSilhouette.value = v; prefs.edit().putBoolean("showSilhouette", v).apply() }
    var manualMode: Boolean
        get() = _manualMode.value
        set(v) { _manualMode.value = v; prefs.edit().putBoolean("manualMode", v).apply() }
    var haptics: Boolean
        get() = _haptics.value
        set(v) { _haptics.value = v; prefs.edit().putBoolean("haptics", v).apply() }
    var showDiagnostics: Boolean
        get() = _showDiagnostics.value
        set(v) { _showDiagnostics.value = v; prefs.edit().putBoolean("showDiagnostics", v).apply() }
    /** Al terminar una frase en Reconocer, pedir que se marque cada palabra (✓/✗). */
    var askFeedback: Boolean
        get() = _askFeedback.value
        set(v) { _askFeedback.value = v; prefs.edit().putBoolean("askFeedback", v).apply() }
    var cameraPosition: CameraPosition
        get() = CameraPosition.from(_camera.value)
        set(v) { _camera.value = v.raw; prefs.edit().putString("cameraPosition", v.raw).apply() }
    var recognitionModel: RecognitionModelChoice
        get() = RecognitionModelChoice.from(_model.value)
        set(v) { _model.value = v.raw; prefs.edit().putString("recognitionModel.v2default", v.raw).apply() }
}
