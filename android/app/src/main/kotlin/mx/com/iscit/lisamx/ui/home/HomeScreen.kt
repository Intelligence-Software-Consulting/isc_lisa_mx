package mx.com.iscit.lisamx.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import mx.com.iscit.lisamx.data.FeatureFlags
import mx.com.iscit.lisamx.ui.components.LisaLogo
import mx.com.iscit.lisamx.ui.components.NavRow
import mx.com.iscit.lisamx.ui.components.PrimaryButton
import mx.com.iscit.lisamx.ui.components.SecondaryButton
import mx.com.iscit.lisamx.ui.components.SectionCard
import mx.com.iscit.lisamx.ui.theme.Brand

/** Bienvenida breve tras el splash del sistema: menos de un segundo, se omite si las animaciones están apagadas. */
@Composable
fun WelcomeSplash(onFinish: () -> Unit) {
    val context = LocalContext.current
    val reduceMotion = remember {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val progress = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (reduceMotion) { onFinish(); return@LaunchedEffect }
        progress.animateTo(1f, tween(500))
        delay(250)
        onFinish()
    }
    Box(Modifier.fillMaxSize().background(Brand.black), contentAlignment = Alignment.Center) {
        LisaLogo(260.dp, Modifier.scale(0.94f + 0.06f * progress.value).alpha(0.85f + 0.15f * progress.value))
    }
}

enum class HomeDestination { RECOGNIZE, PRACTICE, CONTRIBUTE, VOCABULARY, ABOUT, PRIVACY, SUPPORT, SETTINGS }

@Composable
fun HomeScreen(onOpen: (HomeDestination) -> Unit) {
    Box(Modifier.fillMaxSize().background(Brand.black).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LisaLogo(200.dp, Modifier.padding(top = 8.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Reconocimiento de vocabulario LSM", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Brand.white)
                Text("Señas aisladas · procesado en tu dispositivo", style = MaterialTheme.typography.bodyMedium, color = Brand.muted)
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PrimaryButton("Comenzar a reconocer", { onOpen(HomeDestination.RECOGNIZE) }, icon = Icons.Filled.CenterFocusWeak)
                SecondaryButton("Practica una seña", { onOpen(HomeDestination.PRACTICE) }, icon = Icons.Filled.PanTool)
                if (FeatureFlags.CONTRIBUTE) {
                    SecondaryButton("Contribuir con mis señas", { onOpen(HomeDestination.CONTRIBUTE) }, icon = Icons.Filled.VolunteerActivism)
                }
            }
            SectionCard {
                val rows = buildList {
                    add(Triple("Vocabulario", Icons.AutoMirrored.Filled.MenuBook, HomeDestination.VOCABULARY))
                    add(Triple("Acerca de", Icons.Filled.Info, HomeDestination.ABOUT))
                    add(Triple("Privacidad", Icons.Filled.Shield, HomeDestination.PRIVACY))
                    if (FeatureFlags.SUPPORT_TIPS) add(Triple("Apoya el desarrollo", Icons.Filled.Favorite, HomeDestination.SUPPORT))
                    add(Triple("Configuración", Icons.Filled.Settings, HomeDestination.SETTINGS))
                }
                rows.forEachIndexed { i, (title, icon, dest) ->
                    NavRow(title, icon) { onOpen(dest) }
                    if (i < rows.lastIndex) HorizontalDivider(color = Brand.stroke, modifier = Modifier.padding(start = 56.dp))
                }
            }
            Box(Modifier.padding(bottom = 16.dp))
        }
    }
}
