package mx.com.iscit.lisamx.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Identidad LISA Mx: negro profundo, blanco y rojo ISC (#D9121B, provisional hasta la guía oficial).
 * La señal de "listo" es VERDE (decisión del 15-dic): `go` para trazos, `goStrong` con texto blanco.
 */
object Brand {
    val red = Color(0xFFD9121B)
    val go = Color(0xFF34C759)
    val goStrong = Color(0xFF15803D)
    val black = Color(0xFF000000)
    val white = Color.White
    val muted = Color.White.copy(alpha = 0.62f)
    val surface = Color.White.copy(alpha = 0.08f)
    val stroke = Color.White.copy(alpha = 0.16f)
}

private val scheme = darkColorScheme(
    primary = Brand.white,
    onPrimary = Brand.black,
    secondary = Brand.red,
    onSecondary = Brand.white,
    tertiary = Brand.go,
    background = Brand.black,
    onBackground = Brand.white,
    surface = Color(0xFF0E0E0E),
    onSurface = Brand.white,
    surfaceVariant = Color(0xFF1A1A1A),
    onSurfaceVariant = Brand.muted,
    surfaceContainer = Color(0xFF141414),
    surfaceContainerHigh = Color(0xFF1C1C1C),
    error = Brand.red,
    outline = Brand.stroke,
)

@Composable
fun LisaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
