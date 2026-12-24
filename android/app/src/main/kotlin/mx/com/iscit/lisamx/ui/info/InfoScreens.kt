package mx.com.iscit.lisamx.ui.info

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import mx.com.iscit.lisamx.core.framing.CameraPosition
import mx.com.iscit.lisamx.data.AppConfig
import mx.com.iscit.lisamx.data.RecognitionBackend
import mx.com.iscit.lisamx.data.RecognitionModelChoice
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.ui.components.LisaLogo
import mx.com.iscit.lisamx.ui.components.LisaScaffold
import mx.com.iscit.lisamx.ui.components.Paragraph
import mx.com.iscit.lisamx.ui.theme.Brand

@Composable
internal fun InfoPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    LisaScaffold(title, onBack) { mod ->
        Column(mod.verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) { content() }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val container = rememberContainer()
    val context = LocalContext.current
    val model = container.contracts.model
    val status = remember { RecognitionBackend.status(context, container.settings.recognitionModel) }
    InfoPage("Acerca de", onBack) {
        LisaLogo(140.dp, Modifier.align(Alignment.CenterHorizontally))
        Paragraph("LISA Mx es un producto de **Intelligence Software Consulting (ISC)**. Reconoce vocabulario aislado de Lengua de Señas Mexicana a partir de puntos del cuerpo y las manos.")
        Paragraph("Nació de la investigación doctoral MSL-150, con modelos recurrentes publicados en [Sensors 2026, 26(1), 27](https://doi.org/10.3390/s26010027). Datos: [Zenodo 10.5281/zenodo.17783312](https://doi.org/10.5281/zenodo.17783312). Hoy su vocabulario crece con las palabras que propone la comunidad.")
        Paragraph("Las métricas de laboratorio no garantizan el mismo desempeño con otras personas, luz o teléfonos.")
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brand.surface).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Modelo", style = MaterialTheme.typography.titleMedium, color = Brand.white)
            Text(model.model.id, fontFamily = FontFamily.Monospace, color = Brand.white)
            Text("SHA-256 ${model.model.sha256.take(12)}…", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = Brand.muted)
            Text("Contrato ${model.contractVersion}", style = MaterialTheme.typography.bodySmall, color = Brand.muted)
            Text(status.second, fontWeight = FontWeight.SemiBold, color = if (status.first) Brand.white else Brand.red,
                modifier = Modifier.padding(top = 6.dp))
        }
        Paragraph("Contacto: ${AppConfig.CONTACT_EMAIL}")
    }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit) = InfoPage("Privacidad", onBack) {
    Paragraph("**Procesamiento local.** Al reconocer y practicar, la cámara se analiza en tu dispositivo con MediaPipe y el modelo LSTM. No se envían imágenes ni puntos del cuerpo a ningún servidor.")
    Paragraph("**Respeto a la persona que signa.** En modo intérprete apuntas la cámara a otra persona: pídele permiso antes de usarla.")
    Paragraph("**Sin grabación al reconocer.** Reconocer y Practicar no graban, no guardan video y no conservan fotos.")
    Paragraph("**Sin cuenta para reconocer.** Solo pedimos cuenta y datos si decides contribuir con tus señas.")
    Paragraph("**Retención cero.** Las palabras reconocidas solo viven en pantalla mientras usas la cámara.")
    Paragraph("**Calificar es opcional.** Si marcas ✓ o ✗ al terminar una frase, se envía cada palabra, si acertó y las versiones de la app y del modelo, sin tu nombre, tu cuenta ni imágenes. Puedes desactivarlo en Configuración.")
    Paragraph("**Contribuir es opcional.** Solo en «Contribuir con mis señas», con tu cuenta y tu consentimiento expreso, la app procesa tus tomas dentro del teléfono y guarda únicamente los puntos de cuerpo y manos. **Nunca se guarda ni se envía video ni fotos.** Revisas la figura de puntos antes de enviarla; viaja cifrada, con tu código de contribuyente y no con tu nombre, a un almacenamiento privado en México, y se borra del teléfono al confirmarse. Puedes borrar tus tomas o eliminar tu cuenta desde «Mi contribución».")
    Paragraph("**Apoyos.** Si dejas un apoyo económico, Google Play hace el cobro. ISC no recibe tu nombre, tu correo ni los datos de tu tarjeta.")
    Paragraph("[Aviso de privacidad completo](${AppConfig.legal("privacidad")})")
}

@Composable
private fun SectionTitle(text: String) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.muted, modifier = Modifier.padding(start = 4.dp, top = 8.dp))

@Composable
private fun Footer(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = Brand.muted, modifier = Modifier.padding(horizontal = 4.dp))

@Composable
private fun Group(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brand.surface)) { content() }

@Composable
private fun ToggleRow(title: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = if (enabled) Brand.white else Brand.muted, modifier = Modifier.weight(1f))
        Switch(checked, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = Brand.go, checkedThumbColor = Brand.white))
    }
}

@Composable
private fun RadioRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = Brand.white, modifier = Modifier.weight(1f))
        RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Brand.white))
    }
}

@Composable
private fun ValueRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Brand.white, modifier = Modifier.weight(0.4f))
        Text(value, color = Brand.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.6f))
    }
}

@Composable
private fun ActionRow(title: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onClick).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Brand.white, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Divider() = HorizontalDivider(color = Brand.stroke, modifier = Modifier.padding(start = 16.dp))

@Composable
fun SettingsScreen(onBack: () -> Unit, onReplayOnboarding: () -> Unit, onOpenParity: () -> Unit) {
    val container = rememberContainer()
    val s = container.settings
    val context = LocalContext.current
    val choice = s.recognitionModel
    val status = remember(choice) { RecognitionBackend.status(context, choice).second }
    val modelId = remember(choice) {
        RecognitionBackend.bundledModelId(context, choice)
            ?: if (choice == RecognitionModelChoice.V46) container.contracts.model.model.id else "msl150-v2normaug-ep20"
    }

    InfoPage("Configuración", onBack) {
        SectionTitle("Reconocimiento")
        Group {
            RecognitionModelChoice.entries.forEachIndexed { i, c ->
                RadioRow(c.title, choice == c) { s.recognitionModel = c }
                if (i < RecognitionModelChoice.entries.lastIndex) Divider()
            }
        }
        Footer("El v2 (recomendado) se re-entrenó para tolerar mejor la distancia, la orientación y a personas distintas a la del entrenamiento. El v46 original solo funciona en horizontal.")

        SectionTitle("Cámara")
        Group {
            RadioRow("Trasera · intérprete", s.cameraPosition == CameraPosition.BACK) { s.cameraPosition = CameraPosition.BACK }
            Divider()
            RadioRow("Frontal · práctica", s.cameraPosition == CameraPosition.FRONT) { s.cameraPosition = CameraPosition.FRONT }
            Divider()
            ToggleRow("Vista en espejo (frontal)", s.mirrorPreview, enabled = s.cameraPosition == CameraPosition.FRONT) { s.mirrorPreview = it }
            Divider()
            ToggleRow("Mostrar silueta guía", s.showSilhouette) { s.showSilhouette = it }
            Divider()
            ToggleRow("Modo manual (sin guía de encuadre)", s.manualMode) { s.manualMode = it }
        }
        Footer("Con la trasera, apunta el dispositivo a la persona que signa; las instrucciones son para ti. La frontal sirve para practicar. El reconocimiento siempre usa la imagen sin espejo, como en el entrenamiento.")

        SectionTitle("Respuesta")
        Group {
            ToggleRow("Vibración discreta", s.haptics) { s.haptics = it }
            ToggleRow("Calificar cada frase (✓/✗)", s.askFeedback) { s.askFeedback = it }
        }

        SectionTitle("Acerca de esta versión")
        Group {
            ValueRow("App", AppConfig.appVersion)
            Divider()
            ValueRow("Modelo", modelId)
            Divider()
            ValueRow("Motor", status)
            Divider()
            ToggleRow("Mostrar diagnóstico (FPS y latencia)", s.showDiagnostics) { s.showDiagnostics = it }
            Divider()
            ActionRow("Prueba con un video", onOpenParity)
            Divider()
            ActionRow("Ver de nuevo la introducción") { s.onboardingDone = false; onReplayOnboarding() }
        }
    }
}
