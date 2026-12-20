package mx.com.iscit.lisamx.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mx.com.iscit.lisamx.R
import mx.com.iscit.lisamx.ui.theme.Brand

@Composable
fun LisaLogo(height: Dp = 180.dp, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.lisa_logo),
        contentDescription = "LISA Mx. LSM, IA, México",
        modifier = modifier.height(height),
    )
}

/** Botón principal: blanco sobre negro, alto mínimo de 56 dp. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) {
    Button(
        onClick = onClick, enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Brand.white, contentColor = Brand.black,
            disabledContainerColor = Brand.white.copy(alpha = 0.3f), disabledContentColor = Brand.black.copy(alpha = 0.6f)),
    ) {
        if (icon != null) { Icon(icon, contentDescription = null); Spacer(Modifier.width(10.dp)) }
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick, enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Brand.stroke),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Brand.white),
    ) {
        if (icon != null) { Icon(icon, contentDescription = null); Spacer(Modifier.width(10.dp)) }
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Botón rojo de grabar (o gris si aún no se puede). */
@Composable
fun RecordButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Button(
        onClick = onClick, enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Brand.red, contentColor = Brand.white,
            disabledContainerColor = Brand.white.copy(alpha = 0.18f), disabledContentColor = Brand.white.copy(alpha = 0.7f)),
    ) {
        if (icon != null) { Icon(icon, contentDescription = null); Spacer(Modifier.width(10.dp)) }
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Botón redondo sobre la cámara. */
@Composable
fun RoundIconButton(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    IconButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
            .semantics { contentDescription = label },
    ) { Icon(icon, contentDescription = label, tint = if (enabled) Color.White else Color.White.copy(alpha = 0.4f)) }
}

/** Fila de menú con icono, título y flecha. */
@Composable
fun NavRow(title: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Brand.white, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Text(title, color = Brand.white, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Brand.muted)
    }
}

/** Pantalla con barra superior y botón Atrás. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LisaScaffold(title: String, onBack: () -> Unit, content: @Composable (Modifier) -> Unit) {
    Scaffold(
        containerColor = Brand.black,
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Brand.black, titleContentColor = Brand.white,
                    navigationIconContentColor = Brand.white),
            )
        },
    ) { padding -> content(Modifier.padding(padding).fillMaxSize()) }
}

/** ●●○ tomas hechas de las necesarias. */
@Composable
fun TakeDots(done: Int, needed: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier.semantics { contentDescription = "${minOf(done, needed)} de $needed tomas" }) {
        repeat(maxOf(needed, done)) { i ->
            Canvas(Modifier.size(9.dp)) { drawCircle(if (i < done) Brand.go else Brand.white.copy(alpha = 0.3f)) }
        }
    }
}

/** Tarjeta oscura sobre la cámara. */
@Composable
fun OverlayCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(22.dp)).background(Brand.black.copy(alpha = 0.82f)).padding(20.dp),
        contentAlignment = Alignment.Center,
    ) { Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) { content() } }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brand.surface)) { content() }
}

@Composable
fun InfoState(title: String, text: String, icon: ImageVector, action: Pair<String, () -> Unit>? = null) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = Brand.white, modifier = Modifier.size(44.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Brand.white,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(text, color = Brand.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) PrimaryButton(action.first, action.second, Modifier.width(280.dp))
    }
}
