package mx.com.iscit.lisamx.ui.diagnostics

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mx.com.iscit.lisamx.data.RecognitionBackend
import mx.com.iscit.lisamx.platform.detection.HolisticExtractor
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.ui.components.LisaScaffold
import mx.com.iscit.lisamx.ui.components.PrimaryButton
import mx.com.iscit.lisamx.ui.components.SecondaryButton
import mx.com.iscit.lisamx.ui.theme.Brand
import java.io.File
import kotlin.math.roundToInt

/** Pantalla «Prueba con un video» (Configuración). Réplica de `ios/Features/Diagnostics/ParityView.swift`. */
@Composable
fun ParityScreen(onBack: () -> Unit) {
    val container = rememberContainer()
    val contracts = container.contracts
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Elige un video de una persona signando (de la galería o de Archivos).") }
    var progress by remember { mutableDoubleStateOf(0.0) }
    var running by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<ParityRunner.Summary?>(null) }
    var export by remember { mutableStateOf<File?>(null) }

    fun name(i: Int) = contracts.labels[i]?.displayName ?: "#$i"
    fun pct(x: Double) = "${(x * 100).roundToInt()} %"

    fun run(uri: Uri) {
        val title = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "video"
        scope.launch {
            if (!HolisticExtractor.isAvailable(context)) { status = "Falta holistic_landmarker.task en la app (assets/model)."; return@launch }
            running = true; progress = 0.0; summary = null; export = null
            status = "Procesando $title…"
            try {
                val result = withContext(Dispatchers.Default) {
                    val backend = RecognitionBackend.make(context, contracts, container.settings.recognitionModel)
                    backend.analyzer.close() // se usa una instancia propia en modo video
                    if (!backend.isReal) throw IllegalStateException(backend.simulatedReason ?: "Faltan los modelos.")
                    ParityRunner.process(context, uri, title, contracts.model.landmarker.mobileOptions, contracts.model, backend.engine) { p ->
                        scope.launch { progress = p }
                    }
                }
                summary = result.summary; export = result.json
                status = "Listo: $title"
            } catch (e: Exception) {
                status = "Error al procesar: ${e.message ?: "no se pudo leer el video"}"
            } finally {
                running = false
            }
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::run) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::run) }

    LisaScaffold("Prueba con un video", onBack) { mod ->
        Column(mod.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(status, color = Brand.white)
            if (running) LinearProgressIndicator(progress = { progress.toFloat() }, color = Brand.red, trackColor = Brand.stroke, modifier = Modifier.fillMaxWidth())
            PrimaryButton("Elegir video de la galería…", {
                gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            }, icon = Icons.Filled.PhotoLibrary, enabled = !running)
            SecondaryButton("Elegir video de Archivos…", { files.launch(arrayOf("video/*")) }, icon = Icons.Filled.Folder, enabled = !running)
            Text("Usa un video horizontal, con la persona de la cabeza a la cadera. Se procesa en el teléfono: un minuto de video tarda alrededor de un minuto. Usa el modelo elegido en Configuración.",
                style = MaterialTheme.typography.bodySmall, color = Brand.muted)

            summary?.let { s ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brand.surface).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Resultado", style = MaterialTheme.typography.titleMedium, color = Brand.white)
                    Value("Cuadros procesados", "${s.frames}")
                    Value("Velocidad", "%.0f cuadros/s".format(s.processingFPS))
                    Value("Con persona (pose)", pct(s.poseFraction))
                    Value("Con al menos una mano", pct(s.handFraction))
                    Value("Ventanas analizadas", "${s.inferences}")
                    Value("Pausas sin seña (manos abajo)", "${s.idleWindows}")
                    Text("Palabras reconocidas", fontWeight = FontWeight.SemiBold, color = Brand.white, modifier = Modifier.padding(top = 8.dp))
                    Text(if (s.words.isEmpty()) "Ninguna con suficiente confianza" else s.words.joinToString(" · ") { name(it) }, color = Brand.white)
                    if (s.topCandidates.isNotEmpty()) {
                        Text("Lo que más vio el modelo", fontWeight = FontWeight.SemiBold, color = Brand.white, modifier = Modifier.padding(top = 8.dp))
                        Text(s.topCandidates.joinToString(" · ") { "${name(it.index)} ${(it.share * 100).roundToInt()} %" },
                            style = MaterialTheme.typography.bodyMedium, color = Brand.muted)
                    }
                    if (s.handFraction < 0.5) Text("Se detectaron manos en pocos cuadros: revisa luz, distancia y que el video no esté de lado.",
                        style = MaterialTheme.typography.bodySmall, color = Brand.red)
                }
            }
            export?.let { f ->
                SecondaryButton("Compartir puntos (JSON)", {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
                    val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, "Compartir puntos"))
                }, icon = Icons.Filled.Share)
                Text("Para comparar con la laptop: envía el JSON a tu Mac y corre  python3 ml/scripts/compare_parity.py <JSON> <mismo video> <modelo .h5>. Dice si el teléfono detecta los mismos puntos que Python.",
                    style = MaterialTheme.typography.bodySmall, color = Brand.muted)
            }
        }
    }
}

@Composable
private fun Value(title: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Brand.white, modifier = Modifier.weight(1f))
        Text(value, color = Brand.muted)
    }
}
