package mx.com.iscit.lisamx.ui.onboarding

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.NoAccounts
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import mx.com.iscit.lisamx.ui.components.Bullet
import mx.com.iscit.lisamx.ui.components.Heading
import mx.com.iscit.lisamx.ui.components.LisaLogo
import mx.com.iscit.lisamx.ui.components.PrimaryButton
import mx.com.iscit.lisamx.ui.components.SecondaryButton
import mx.com.iscit.lisamx.ui.components.findActivity
import mx.com.iscit.lisamx.ui.theme.Brand

/** Primera apertura sin cuenta: propósito, privacidad, permiso de cámara en contexto y tutorial breve. */
@Composable
fun OnboardingScreen(onFinish: () -> Unit) {
    val lastPage = 3
    val pager = rememberPagerState { lastPage + 1 }
    val scope = rememberCoroutineScope()
    fun go(page: Int) = scope.launch { pager.animateScrollToPage(page.coerceIn(0, lastPage)) }

    Box(Modifier.fillMaxSize().background(Brand.black).safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            HorizontalPager(pager, Modifier.weight(1f)) { page ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 600.dp)) {
                        when (page) {
                            0 -> PurposePage()
                            1 -> PrivacyPage()
                            2 -> CameraPermissionPage(onContinue = { go(3) })
                            else -> TutorialPage()
                        }
                    }
                }
            }
            PageDots(pager.currentPage, lastPage + 1)
            Box(Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 24.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
                when (pager.currentPage) {
                    lastPage -> PrimaryButton("Empezar", onFinish, Modifier.widthIn(max = 520.dp))
                    2 -> {}
                    else -> PrimaryButton("Continuar", { go(pager.currentPage + 1) }, Modifier.widthIn(max = 520.dp))
                }
            }
        }
        if (pager.currentPage == lastPage || pager.currentPage == 1) {
            TextButton(
                onClick = { if (pager.currentPage == lastPage) onFinish() else go(2) },
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            ) { Text("Omitir", color = Brand.muted, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun PageDots(current: Int, count: Int) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).semantics { contentDescription = "Página ${current + 1} de $count" },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        repeat(count) { i ->
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (i == current) Brand.white else Brand.white.copy(alpha = 0.3f)))
        }
    }
}

@Composable
private fun OnboardingPage(icon: ImageVector?, title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp).padding(bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = Brand.white, modifier = Modifier.padding(top = 48.dp).size(44.dp))
        Heading(title)
        content()
    }
}

@Composable
private fun PurposePage() {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp).padding(bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LisaLogo(220.dp, Modifier.padding(top = 24.dp))
        Text("Reconocimiento de vocabulario LSM", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, color = Brand.white)
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Bullet(Icons.Filled.PanTool, "Apunta la cámara de tu dispositivo a una persona que signa y LISA Mx muestra en pantalla las señas aisladas de Lengua de Señas Mexicana que reconoce.")
            Bullet(Icons.AutoMirrored.Filled.MenuBook, "Su vocabulario nació de una investigación doctoral y crece con las palabras que propone la comunidad.")
            Bullet(Icons.Filled.WarningAmber, "No traduce conversaciones ni frases, y no sustituye a una persona intérprete ni la atención médica.")
        }
    }
}

@Composable
private fun PrivacyPage() = OnboardingPage(Icons.Filled.Shield, "Tu privacidad") {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Bullet(Icons.Filled.Smartphone, "La cámara se procesa en tu dispositivo.")
        Bullet(Icons.Filled.VideocamOff, "Al reconocer no grabamos ni guardamos video.")
        Bullet(Icons.Filled.NoAccounts, "No necesitas cuenta ni datos personales.")
        Bullet(Icons.Filled.CloudOff, "Nada sale de tu teléfono para reconocer una seña.")
    }
}

private enum class CamStatus { NOT_ASKED, GRANTED, DENIED }

@Composable
private fun CameraPermissionPage(onContinue: () -> Unit) {
    val context = LocalContext.current
    fun read(asked: Boolean): CamStatus = when {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> CamStatus.GRANTED
        asked && context.findActivity()?.let { !ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA) } == true -> CamStatus.DENIED
        else -> CamStatus.NOT_ASKED
    }
    var asked by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(read(false)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asked = true; status = if (it) CamStatus.GRANTED else read(true).let { s -> if (s == CamStatus.GRANTED) s else CamStatus.DENIED }
    }
    // Al volver de Ajustes del sistema se vuelve a leer el permiso.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { val s = read(asked); if (s == CamStatus.GRANTED || !asked) status = s } }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    OnboardingPage(Icons.Filled.CameraAlt, "Permiso de cámara") {
        Text("LISA Mx usa la cámara trasera para ver las manos, el rostro y los hombros de la persona que signa. También puedes usar la frontal para practicar. Puedes pausarla cuando quieras.",
            style = MaterialTheme.typography.bodyLarge, color = Brand.white.copy(alpha = 0.9f))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
            when (status) {
                CamStatus.GRANTED -> {
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Brand.go)
                        Text("  Cámara permitida", style = MaterialTheme.typography.titleMedium, color = Brand.white)
                    }
                    PrimaryButton("Continuar", onContinue)
                }
                CamStatus.DENIED -> {
                    Text("El acceso a la cámara está desactivado. Actívalo en Ajustes para poder reconocer señas.",
                        style = MaterialTheme.typography.bodyMedium, color = Brand.muted)
                    PrimaryButton("Abrir Ajustes", {
                        context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    })
                    SecondaryButton("Continuar sin cámara", onContinue)
                }
                CamStatus.NOT_ASKED -> {
                    PrimaryButton("Permitir cámara", { launcher.launch(Manifest.permission.CAMERA) })
                    SecondaryButton("Ahora no", onContinue)
                }
            }
        }
    }
}

@Composable
private fun TutorialPage() = OnboardingPage(Icons.Filled.AccessibilityNew, "Cómo encuadrar") {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Bullet(Icons.Filled.RecordVoiceOver, "Pide permiso a la persona que signa y apunta la cámara trasera hacia ella.")
        Bullet(Icons.Filled.ScreenRotation, "Sostén el dispositivo estable. En horizontal reconoce mejor; en vertical también funciona, con menor precisión.")
        Bullet(Icons.Filled.CropFree, "Encuadra su cabeza, hombros y torso, como en la silueta, con espacio a los lados para las manos.")
        Bullet(Icons.Filled.WbSunny, "Busca buena luz sobre la persona, no a sus espaldas.")
        Bullet(Icons.Filled.Verified, "Cuando veas «Listo para signar», la persona puede signar y verás la palabra en pantalla.")
    }
    Text("La silueta es una guía, no un molde: si la persona usa silla de ruedas o su cuerpo no coincide, puedes ocultarla o usar el modo manual en Configuración.",
        style = MaterialTheme.typography.bodySmall, color = Brand.muted)
}
