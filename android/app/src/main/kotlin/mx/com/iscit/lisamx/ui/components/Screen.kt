package mx.com.iscit.lisamx.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

fun Context.findActivity(): Activity? {
    var c = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

/** Orientación de una pantalla; al salir vuelve a vertical (como iOS: todo vertical salvo la cámara). */
@Composable
fun LockOrientation(orientation: Int) {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(orientation) {
        activity.requestedOrientation = orientation
        onDispose { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
    }
}

/** Pantalla de cámara: sin barras del sistema y sin apagarse mientras se usa. */
@Composable
fun ImmersiveCameraWindow() {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(Unit) {
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

/** TalkBack activo: anunciar cambios. */
fun Context.isScreenReaderOn(): Boolean =
    (getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.let { it.isEnabled && it.isTouchExplorationEnabled } == true

/** Vibración discreta compatible con Android 8+ (CONFIRM/REJECT existen desde Android 11). */
fun android.view.View.lisaHaptic(ok: Boolean?) {
    val modern = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
    performHapticFeedback(when (ok) {
        true -> if (modern) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.VIRTUAL_KEY
        false -> if (modern) android.view.HapticFeedbackConstants.REJECT else android.view.HapticFeedbackConstants.LONG_PRESS
        null -> android.view.HapticFeedbackConstants.CLOCK_TICK
    })
}
