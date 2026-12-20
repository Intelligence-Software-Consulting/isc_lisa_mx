package mx.com.iscit.lisamx.core.contribution

import mx.com.iscit.lisamx.core.inference.KeypointFrame
import mx.com.iscit.lisamx.core.inference.KeypointLayout
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.roundToLong

/**
 * Puntos de una toma de contribución. Es lo ÚNICO que sale del teléfono: la app no graba ni sube video.
 *
 * Se sube como CSV con el formato exacto de la tesis (`LSM_DATA_02_TOTAL_CSV`):
 *  - sin encabezado, una fila por cuadro analizado, 230 columnas;
 *  - `VIDEO_SAMPLE` (toma), `CLASSIFICATION` (palabra o id de propuesta), `FRAME` (desde 0), `TIMESTAMP` (ms);
 *  - 226 valores en el orden de COLUMNAS de la tesis: RH63 | LH63 | POSE100 (el modelo usa POSE | LH | RH);
 *  - imagen SIN espejo, coordenadas crudas de MediaPipe, bloque ausente = 0.0.
 */
class KeypointRecording(frames: List<KeypointFrame>, startTime: Double, val take: Int, val classification: String) {
    /** Cuadros en el orden del modelo (POSE | LH | RH), para la revisión en pantalla. */
    val frames: List<FloatArray> = frames.map { it.values }
    /** Milisegundos desde el primer cuadro de la toma (una décima de precisión). */
    val timestampsMs: List<Double> = frames.map { ((it.timestamp - startTime) * 10_000).roundToLong() / 10.0 }
    /** Pose y al menos una mano. */
    val valid: List<Boolean> = frames.map { it.isAdmissible }

    fun csv(): String {
        val label = classification.replace(',', '_').replace('\n', '_')
        val sb = StringBuilder(frames.size * 2400)
        frames.forEachIndexed { i, f ->
            sb.append(take).append(',').append(label).append(',').append(i).append(',').append(format(timestampsMs[i]))
            for (v in thesisColumns(f)) sb.append(',').append(format(v.toDouble()))
            sb.append('\n')
        }
        return sb.toString()
    }

    fun csvBytes(): ByteArray = csv().toByteArray(Charsets.UTF_8)

    companion object {
        const val CSV_COLUMNS = 4 + KeypointLayout.FEATURES_PER_FRAME // 230

        /** Valor con 6 decimales como mucho, sin ceros sobrantes; "0.0" para los ausentes, igual que la tesis. */
        fun format(v: Double): String {
            if (!v.isFinite() || v == 0.0) return "0.0"
            var s = BigDecimal(v).setScale(6, RoundingMode.HALF_EVEN).toPlainString()
            if (s.contains('.')) s = s.trimEnd('0')
            if (s.endsWith(".")) s += "0"
            if (!s.contains('.')) s += ".0"
            return if (s == "-0.0") "0.0" else s
        }

        /** Una fila de 226 en el orden de columnas de la tesis (RH | LH | POSE). */
        fun thesisColumns(v: FloatArray): FloatArray {
            val h = KeypointLayout.HAND_LENGTH
            val out = FloatArray(KeypointLayout.FEATURES_PER_FRAME)
            System.arraycopy(v, KeypointLayout.RIGHT_HAND_OFFSET, out, 0, h)
            System.arraycopy(v, KeypointLayout.LEFT_HAND_OFFSET, out, h, h)
            System.arraycopy(v, KeypointLayout.POSE_OFFSET, out, 2 * h, KeypointLayout.POSE_LENGTH)
            return out
        }

        /** Inverso de `thesisColumns`: de RH | LH | POSE al orden del modelo POSE | LH | RH. */
        fun modelOrder(c: FloatArray): FloatArray {
            require(c.size == KeypointLayout.FEATURES_PER_FRAME)
            val h = KeypointLayout.HAND_LENGTH
            return c.copyOfRange(2 * h, c.size) + c.copyOfRange(h, 2 * h) + c.copyOfRange(0, h)
        }
    }
}
