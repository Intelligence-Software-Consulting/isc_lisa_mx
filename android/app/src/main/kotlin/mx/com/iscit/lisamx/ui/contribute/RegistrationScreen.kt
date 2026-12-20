package mx.com.iscit.lisamx.ui.contribute

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import mx.com.iscit.lisamx.core.contribution.RegistrationForm
import mx.com.iscit.lisamx.core.contribution.RegistrationForm.Consent
import mx.com.iscit.lisamx.data.AppConfig
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.ui.components.PrimaryButton
import mx.com.iscit.lisamx.ui.theme.Brand

enum class RegistrationMode { NEW, CONSENT_UPDATE, BECOME_SIGNER }

/**
 * Registro nativo: los mismos datos y consentimientos que `lisa.iscit.com.mx/registro.html`.
 * Si la persona ya se registró en la web con la misma cuenta de Google, la app no muestra esto.
 */
@Composable
fun RegistrationScreen(mode: RegistrationMode) {
    val container = rememberContainer()
    val store = container.contributions
    val auth = container.auth
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf(RegistrationForm()) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (form.nombre.isEmpty()) auth.displayName?.let { form = form.copy(nombre = it) }
        if (mode == RegistrationMode.BECOME_SIGNER) form = form.copy(ruta = RegistrationForm.Ruta.AMBOS)
    }
    val intro = when (mode) {
        RegistrationMode.NEW -> "Un registro breve para que tus tomas cuenten. Solo personas mayores de 18 años."
        RegistrationMode.CONSENT_UPDATE -> "Actualizamos el aviso de privacidad o el consentimiento. Revísalos y confirma tus datos para seguir grabando."
        RegistrationMode.BECOME_SIGNER -> "Para grabar señas, confirma tus datos y acepta el uso de tus señas y los términos de contribución."
    }
    fun toggle(c: Consent, on: Boolean) { form = form.copy(consents = if (on) form.consents + c else form.consents - c) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(intro, style = MaterialTheme.typography.bodyMedium, color = Brand.muted)

        Header("Cómo quieres participar")
        Group {
            listOf(RegistrationForm.Ruta.SIGNANTE, RegistrationForm.Ruta.AMBOS).forEach { r ->
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(form.ruta == r, role = Role.RadioButton) { form = form.copy(ruta = r) }
                    .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.title, color = Brand.white, modifier = Modifier.weight(1f))
                    RadioButton(form.ruta == r, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Brand.white))
                }
            }
            if (form.ruta == RegistrationForm.Ruta.AMBOS) {
                Picker("Aportación que te interesa", listOf(RegistrationForm.Option("20", "$20 MXN"), RegistrationForm.Option("50", "$50 MXN"),
                    RegistrationForm.Option("100", "$100 MXN"), RegistrationForm.Option("otro", "Otro monto")), form.monto) { form = form.copy(monto = it) }
                Text("Aún no cobramos nada. Te avisaremos cuando abran los pagos.", style = MaterialTheme.typography.bodySmall,
                    color = Brand.muted, modifier = Modifier.padding(16.dp))
            }
        }

        Header("Perfil")
        Group {
            Field("Nombre", form.nombre, KeyboardCapitalization.Words) { form = form.copy(nombre = it) }
            Picker("Estado donde vives", RegistrationForm.ESTADOS.map { RegistrationForm.Option(it) }, form.estado) { form = form.copy(estado = it) }
            Picker("Rango de edad", RegistrationForm.EDADES, form.edad) { form = form.copy(edad = it) }
            Picker("Tu relación con la LSM", RegistrationForm.RELACIONES, form.relacion) { form = form.copy(relacion = it) }
            Picker("Años usando LSM", RegistrationForm.ANIOS, form.anios) { form = form.copy(anios = it) }
            Picker("Mano dominante", RegistrationForm.MANOS, form.mano) { form = form.copy(mano = it) }
            Field("Comunidad o asociación (opcional)", form.comunidad) { form = form.copy(comunidad = it) }
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(form.mayorDeEdad, role = Role.Switch) { form = form.copy(mayorDeEdad = it) }
                .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Tengo 18 años o más", color = Brand.white, modifier = Modifier.weight(1f))
                Switch(form.mayorDeEdad, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = Brand.go))
            }
        }

        Header("Obligatorio")
        Group {
            ConsentRow("Aviso de privacidad", "Leí el aviso de privacidad integral y acepto el tratamiento de mis datos para las finalidades necesarias.",
                Consent.PRIVACY in form.consents, "Leer el aviso" to "privacidad") { toggle(Consent.PRIVACY, it) }
            ConsentRow("Uso de mis señas para entrenar a LISA",
                "Doy mi consentimiento expreso para que ISC guarde y use los puntos de cuerpo y manos que la app calcula en mi teléfono al grabar mis señas, solo para investigar, entrenar y evaluar los modelos de LISA Mx. La app no guarda ni envía video ni fotos.",
                Consent.IMAGE_TRAINING in form.consents, "Leer el consentimiento" to "consentimiento") { toggle(Consent.IMAGE_TRAINING, it) }
            ConsentRow("Términos de contribución", "Acepto los términos de contribución, incluida la licencia no exclusiva y gratuita sobre mis tomas.",
                Consent.CONTRIBUTION_TERMS in form.consents, "Leer los términos" to "terminos") { toggle(Consent.CONTRIBUTION_TERMS, it) }
        }
        Header("Opcional")
        Group {
            ConsentRow("Reconocimiento público", "Pueden mencionar mi nombre entre las personas que apoyan a LISA Mx.",
                Consent.PUBLIC_CREDIT in form.consents) { toggle(Consent.PUBLIC_CREDIT, it) }
            ConsentRow("Avisos por correo", "Quiero recibir noticias del lanzamiento y de nuevas palabras.",
                Consent.NEWSLETTER in form.consents) { toggle(Consent.NEWSLETTER, it) }
        }
        Text("Puedes retirar tu participación cuando quieras desde «Mi contribución». Versión del aviso: ${store.rules.consentVersion}.",
            style = MaterialTheme.typography.bodySmall, color = Brand.muted)

        error?.let { Text(it, color = Brand.red) }
        PrimaryButton(if (sending) "Enviando…" else "Aceptar y continuar", {
            val p = form.problem
            if (p != null) { error = p; return@PrimaryButton }
            scope.launch {
                sending = true; error = null
                if (!store.register(form)) error = store.errorMessage
                sending = false
            }
        }, enabled = !sending)
        Box(Modifier.padding(bottom = 24.dp))
    }
}

@Composable
private fun Header(text: String) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.muted, modifier = Modifier.padding(top = 10.dp, start = 4.dp))

@Composable
private fun Group(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brand.surface)) { content() }

@Composable
private fun Field(label: String, value: String, caps: KeyboardCapitalization = KeyboardCapitalization.Sentences, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = caps),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Brand.white, unfocusedBorderColor = Brand.stroke),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
}

/** Selector con «Elige» como valor vacío (como los Picker de iOS). */
@Composable
private fun Picker(title: String, options: List<RegistrationForm.Option>, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.DropdownList) { open = true }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Brand.white, modifier = Modifier.weight(1f))
            Text(options.firstOrNull { it.value == value }?.title ?: "Elige", color = Brand.muted)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Brand.muted)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(o.title) }, onClick = { onChange(o.value); open = false }) }
        }
    }
}

@Composable
private fun ConsentRow(title: String, text: String, checked: Boolean, link: Pair<String, String>? = null, onChange: (Boolean) -> Unit) {
    val uri = LocalUriHandler.current
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).padding(16.dp),
        verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Checkbox(checked, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = Brand.go))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Brand.white, fontWeight = FontWeight.SemiBold)
            Text(text, style = MaterialTheme.typography.bodySmall, color = Brand.muted)
            if (link != null) TextButton(onClick = { uri.openUri(AppConfig.legal(link.second)) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Text(link.first, style = MaterialTheme.typography.bodySmall, color = Brand.white)
            }
        }
    }
}
