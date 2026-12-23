package mx.com.iscit.lisamx.ui.info

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import mx.com.iscit.lisamx.data.AppConfig
import mx.com.iscit.lisamx.platform.support.TipStore
import mx.com.iscit.lisamx.platform.support.TipStore.Phase
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.ui.components.Paragraph
import mx.com.iscit.lisamx.ui.components.SecondaryButton
import mx.com.iscit.lisamx.ui.theme.Brand

/** «Apoya el desarrollo»: apoyo voluntario a ISC con el cobro de Google Play. */
@Composable
fun SupportScreen(onBack: () -> Unit) {
    val store = rememberContainer().tips
    val activity = LocalActivity.current
    LaunchedEffect(Unit) { store.refresh() }
    DisposableEffect(Unit) { onDispose { store.dismissMessage() } }

    InfoPage("Apoya el desarrollo", onBack) {
        Paragraph("LISA Mx es gratuita y lo seguirá siendo para todas las personas. Si quieres ayudar a que mejore, puedes dejar un apoyo voluntario a **Intelligence Software Consulting (ISC)**, el equipo que la desarrolla.")
        when {
            store.tips.isNotEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val button: @Composable (TipStore.Tip) -> Unit = { tip ->
                    TipButton(tip, busy = store.phase == Phase.Purchasing(tip.details.productId), enabled = !store.isPurchasing) {
                        if (activity != null) store.purchase(activity, tip)
                    }
                }
                store.mainTips.forEach { button(it) }
                if (store.otherTips.isNotEmpty()) {
                    Text("Otro monto", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Brand.white,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() })
                    store.otherTips.forEach { button(it) }
                }
            }
            store.isLoading -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = Brand.white, modifier = Modifier.size(24.dp))
                Text("Consultando Google Play…", color = Brand.muted)
            }
            else -> {
                Paragraph("Los apoyos no están disponibles en este momento.")
                SecondaryButton("Reintentar", { store.refresh() })
            }
        }
        PhaseMessage(store.phase)
        Paragraph("Tu apoyo no desbloquea funciones ni palabras: la app es la misma para todas las personas.")
        Paragraph("Google Play hace el cobro con tu cuenta. ISC no recibe los datos de tu tarjeta. No es un donativo deducible de impuestos.")
        Paragraph("[Términos de las aportaciones](${AppConfig.legal("terminos")})")
    }
}

@Composable
private fun TipButton(tip: TipStore.Tip, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Brand.white, contentColor = Brand.black,
            disabledContainerColor = Brand.white.copy(alpha = 0.3f), disabledContentColor = Brand.black.copy(alpha = 0.6f)),
    ) {
        Text(tip.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (busy) CircularProgressIndicator(color = Brand.black, modifier = Modifier.size(22.dp))
        else Text(tip.price, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PhaseMessage(phase: Phase) {
    val (icon, text) = when (phase) {
        Phase.Idle, is Phase.Purchasing -> return
        Phase.Pending -> Icons.Filled.Schedule to "Tu apoyo está pendiente de pago. Google Play lo confirmará cuando se complete."
        Phase.Thanks -> Icons.Filled.Favorite to "¡Gracias! Recibimos tu apoyo para LISA Mx."
        is Phase.Failed -> Icons.Filled.Warning to phase.reason
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (phase == Phase.Thanks) Brand.goStrong else Brand.surface)
            .padding(16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Brand.white)
        Text(text, color = Brand.white, fontWeight = FontWeight.SemiBold)
    }
}
