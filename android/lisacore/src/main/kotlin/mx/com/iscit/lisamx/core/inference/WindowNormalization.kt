package mx.com.iscit.lisamx.core.inference

import kotlin.math.sqrt

/**
 * Normalización por ventana de los modelos re-entrenados (16-dic-2026). Réplica exacta de
 * `ml/scripts/retrain/norm.py` y de `ios/LisaCore/.../WindowNormalization.swift`.
 *
 * 1. Centro = mediana (cuadros con pose) del punto medio de los hombros (11, 12).
 *    Escala = mediana del ancho de hombros medido con la relación de aspecto (mínimo 0.05).
 * 2. x' = (x − cx)/w, y' = (y − cy)·aspect/w, z' = z/w, en pose y manos; los bloques ausentes siguen en 0.
 * 3. v2: visibility = 1; cada mano = muñeca (coords del cuerpo) + dedos relativos a la muñeca,
 *    divididos por |muñeca − base del dedo medio| (mínimo 0.001) y multiplicados por 0.25.
 */
object WindowNormalization {
    enum class Kind {
        NONE, V2;

        companion object {
            fun fromManifest(value: String?): Kind = if (value == "window_norm_v2") V2 else NONE
        }
    }

    private const val FRAMES = 30
    private const val FEATURES = 226

    fun apply(kind: Kind, input: FloatArray, imageAspect: Float): FloatArray {
        if (kind != Kind.V2 || input.size != FRAMES * FEATURES) return input
        val aspect = imageAspect
        val x = input.copyOf()
        fun present(f: Int, off: Int, len: Int): Boolean {
            val b = f * FEATURES + off
            for (i in b until b + len) if (x[i] != 0f) return true
            return false
        }
        val cxs = ArrayList<Float>(); val cys = ArrayList<Float>(); val ws = ArrayList<Float>()
        val poseOK = BooleanArray(FRAMES)
        for (f in 0 until FRAMES) {
            val b = f * FEATURES
            poseOK[f] = present(f, 0, 100)
            if (!poseOK[f]) continue
            val lx = x[b + 44]; val ly = x[b + 45]; val rx = x[b + 48]; val ry = x[b + 49]
            cxs += (lx + rx) / 2; cys += (ly + ry) / 2
            val dy = (ly - ry) * aspect
            ws += sqrt((lx - rx) * (lx - rx) + dy * dy)
        }
        val cx = if (cxs.isEmpty()) 0.5f else median(cxs)
        val cy = if (cys.isEmpty()) 0.5f else median(cys)
        val w = if (ws.isEmpty()) 0.18f else maxOf(median(ws), 0.05f)

        for (f in 0 until FRAMES) {
            val b = f * FEATURES
            val lOK = present(f, 100, 63); val rOK = present(f, 163, 63)
            if (poseOK[f]) {
                for (j in 0 until 25) {
                    val i = b + j * 4
                    x[i] = (x[i] - cx) / w
                    x[i + 1] = (x[i + 1] - cy) * aspect / w
                    x[i + 2] = x[i + 2] / w
                    x[i + 3] = 1f // v2: visibility fija
                }
            }
            for ((off, ok) in arrayOf(100 to lOK, 163 to rOK)) {
                if (!ok) continue
                for (j in 0 until 21) {
                    val i = b + off + j * 3
                    x[i] = (x[i] - cx) / w
                    x[i + 1] = (x[i + 1] - cy) * aspect / w
                    x[i + 2] = x[i + 2] / w
                }
                val wr = b + off; val mid = b + off + 27 // muñeca (0) y base del dedo medio (9)
                val dx = x[mid] - x[wr]; val dy = x[mid + 1] - x[wr + 1]
                val size = maxOf(sqrt(dx * dx + dy * dy), 0.001f)
                val w0x = x[wr]; val w0y = x[wr + 1]; val w0z = x[wr + 2]
                for (j in 1 until 21) {
                    val i = b + off + j * 3
                    x[i] = (x[i] - w0x) / size * 0.25f
                    x[i + 1] = (x[i + 1] - w0y) / size * 0.25f
                    x[i + 2] = (x[i + 2] - w0z) / size * 0.25f
                }
            }
        }
        return x
    }

    /** Mediana como numpy (promedio de los dos centrales si la cantidad es par). */
    internal fun median(v: List<Float>): Float {
        val s = v.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }
}
