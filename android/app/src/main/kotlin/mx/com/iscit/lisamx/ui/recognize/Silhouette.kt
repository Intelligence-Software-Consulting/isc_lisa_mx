package mx.com.iscit.lisamx.ui.recognize

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import mx.com.iscit.lisamx.core.framing.FramingState
import mx.com.iscit.lisamx.core.framing.SilhouetteGeometry
import mx.com.iscit.lisamx.ui.theme.Brand

/** Estado visual de la silueta: cambia el trazo (punteado → sólido) y el color, y siempre va con texto. */
enum class SilhouetteStyle {
    NEUTRAL, ACTIVE, READY;

    companion object {
        fun of(s: FramingState) = when (s) {
            is FramingState.Searching -> NEUTRAL
            is FramingState.Stabilizing -> ACTIVE
            FramingState.Ready -> READY
        }
    }
}

/** Rectángulo de la imagen dentro del contenedor (vista previa sin recorte, 16:9 o 9:16). */
fun imageRect(container: Size, landscape: Boolean): Rect {
    val ar = if (landscape) 16f / 9f else 9f / 16f
    val w: Float; val h: Float
    if (container.width / container.height > ar) { h = container.height; w = h * ar } else { w = container.width; h = w / ar }
    return Rect(Offset((container.width - w) / 2, (container.height - h) / 2), Size(w, h))
}

/**
 * Silueta guía de cabeza, hombros, torso y zonas de manos, dibujada en coordenadas normalizadas de la
 * imagen a partir de `SilhouetteGeometry`. Réplica de `SilhouetteOverlay.swift`.
 */
@Composable
fun SilhouetteOverlay(style: SilhouetteStyle, mirrored: Boolean, geometry: SilhouetteGeometry, landscape: Boolean, modifier: Modifier = Modifier) {
    val color by animateColorAsState(
        when (style) {
            SilhouetteStyle.NEUTRAL -> Color.White.copy(alpha = 0.45f)
            SilhouetteStyle.ACTIVE -> Color.White.copy(alpha = 0.9f)
            SilhouetteStyle.READY -> Brand.go
        }, label = "silueta",
    )
    Canvas(modifier.clearAndSetSemantics { }) {
        val rect = imageRect(size, landscape)
        val body = silhouettePath(rect, geometry, mirrored)
        val dpx = density
        val stroke = when (style) {
            SilhouetteStyle.NEUTRAL -> Stroke(3 * dpx, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10 * dpx, 8 * dpx)))
            SilhouetteStyle.ACTIVE -> Stroke(4 * dpx, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18 * dpx, 4 * dpx)))
            SilhouetteStyle.READY -> Stroke(5 * dpx, cap = StrokeCap.Round)
        }
        if (style != SilhouetteStyle.READY) drawPath(body, Color.White.copy(alpha = 0.06f), style = Fill)
        drawPath(body, Color.Black.copy(alpha = 0.35f), style = Stroke(stroke.width + 3 * dpx, cap = StrokeCap.Round))
        drawPath(body, color, style = stroke)
        drawHandZones(rect, geometry, mirrored, color.copy(alpha = color.alpha * 0.7f), dpx)
    }
}

private fun silhouettePath(rect: Rect, g: SilhouetteGeometry, mirrored: Boolean): Path {
    fun pt(x: Double, y: Double): Offset {
        val xx = if (mirrored) 1 - x else x
        return Offset((rect.left + xx * rect.width).toFloat(), (rect.top + y * rect.height).toFloat())
    }
    val shoulderW = g.shoulderWidth
    // Distancias verticales proporcionales al ancho de hombros (en píxeles), para 16:9 y 9:16.
    val unit = shoulderW * rect.width / rect.height
    val p = Path()
    val headW = (shoulderW * 0.42 * rect.width).toFloat()
    val headH = headW * 1.3f
    val headCenter = pt(g.noseX, g.noseY - unit * 0.062)
    p.addOval(Rect(headCenter.x - headW / 2, headCenter.y - headH / 2, headCenter.x + headW / 2, headCenter.y + headH / 2))

    val neckTop = Offset(headCenter.x, headCenter.y + headH / 2)
    val neckHalf = headW * 0.22f
    val neckY = pt(0.0, g.shoulderY - unit * 0.185).y
    val shL = pt(g.rightShoulderX - shoulderW * 0.08, g.shoulderY + unit * 0.062)
    val shR = pt(g.leftShoulderX + shoulderW * 0.08, g.shoulderY + unit * 0.062)
    val hipHalf = shoulderW * 0.36
    val hipL = pt(g.noseX - hipHalf, g.hipsY); val hipR = pt(g.noseX + hipHalf, g.hipsY)

    p.moveTo(neckTop.x - neckHalf, neckTop.y - 2)
    p.lineTo(neckTop.x - neckHalf, neckY)
    p.quadraticTo(shL.x + (neckTop.x - shL.x) * 0.25f, neckY, shL.x, shL.y)
    p.quadraticTo(shL.x, (shL.y + hipL.y) / 2, hipL.x, hipL.y)
    p.moveTo(neckTop.x + neckHalf, neckTop.y - 2)
    p.lineTo(neckTop.x + neckHalf, neckY)
    p.quadraticTo(shR.x - (shR.x - neckTop.x) * 0.25f, neckY, shR.x, shR.y)
    p.quadraticTo(shR.x, (shR.y + hipR.y) / 2, hipR.x, hipR.y)
    return p
}

/** Zonas de acción de las manos, a la altura del pecho y a ambos lados. */
private fun DrawScope.drawHandZones(rect: Rect, g: SilhouetteGeometry, mirrored: Boolean, color: Color, dpx: Float) {
    val unit = g.shoulderWidth * rect.width / rect.height
    val w = (g.leftShoulderX - g.rightShoulderX) * rect.width
    val r = (w * 0.22).toFloat()
    for (x in listOf(g.rightShoulderX - g.shoulderWidth * 0.15, g.leftShoulderX + g.shoulderWidth * 0.15)) {
        val xx = if (mirrored) 1 - x else x
        val c = Offset((rect.left + xx * rect.width).toFloat(), (rect.top + (g.shoulderY + unit * 0.49) * rect.height).toFloat())
        drawRoundRect(color, topLeft = Offset(c.x - r, c.y - r * 1.1f), size = Size(2 * r, 2.2f * r),
            cornerRadius = CornerRadius(r * 0.6f), style = Stroke(2 * dpx, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * dpx, 6 * dpx))))
    }
}
