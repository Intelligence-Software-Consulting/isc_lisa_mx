package mx.com.iscit.lisamx.core.recognition

import mx.com.iscit.lisamx.core.inference.KeypointLayout
import kotlin.math.abs

/**
 * Evita inferir cuando nadie está signando (manos en reposo). Deja pasar una ventana solo si, en al
 * menos `minRaisedFraction` de sus cuadros, alguna muñeca está a menos de `maxWristDepth` anchos de
 * hombros por debajo de la línea de hombros. Calibración en `SigningActivityGate.swift`.
 */
data class SigningActivityGate(val maxWristDepth: Float = 0.8f, val minRaisedFraction: Float = 0.25f) {
    /** @param values ventana plana [cuadros × 226] en coordenadas de imagen (antes de normalizar). */
    fun isSigning(values: FloatArray, frames: Int, imageAspect: Float): Boolean {
        val n = KeypointLayout.FEATURES_PER_FRAME
        if (frames <= 0 || values.size != frames * n) return true
        val widths = ArrayList<Float>(); val ys = ArrayList<Float>()
        for (f in 0 until frames) {
            val b = f * n
            val lx = values[b + 44]; val ly = values[b + 45]; val rx = values[b + 48]; val ry = values[b + 49]
            if (!((lx != 0f || ly != 0f) && (rx != 0f || ry != 0f))) continue
            widths += abs(lx - rx); ys += (ly + ry) / 2
        }
        if (widths.isEmpty()) return true // sin hombros no se puede juzgar: no bloquear
        val width = widths.sorted()[widths.size / 2]
        val shoulderY = ys.sorted()[ys.size / 2]
        val widthInY = width / maxOf(imageAspect, 0.01f)
        if (widthInY <= 0f) return true
        var raised = 0
        for (f in 0 until frames) {
            val b = f * n
            for (offset in intArrayOf(100, 163)) {
                val x = values[b + offset]; val y = values[b + offset + 1]
                if (x == 0f && y == 0f) continue
                if ((y - shoulderY) / widthInY < maxWristDepth) { raised += 1; break }
            }
        }
        return raised.toFloat() / frames >= minRaisedFraction
    }
}
