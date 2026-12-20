package mx.com.iscit.lisamx.core.contribution

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import mx.com.iscit.lisamx.core.contract.LisaJson
import java.io.File
import java.util.UUID

/** Toma revisada por la persona y lista para subir. Se guarda en disco hasta que el servidor la confirme. */
@Serializable
data class PendingTake(
    val id: String,
    val request: UploadRequest,
    /** CSV de puntos (formato de la tesis). No hay video. */
    val keypointsFile: String,
    val createdAtMs: Long,
    val attempts: Int = 0,
    val lastError: String? = null,
) {
    val title: String get() = request.label ?: request.suggestionId ?: "toma"
}

sealed interface UploadOutcome {
    data class Accepted(val result: CommitResult) : UploadOutcome
    /** Quedó en la cola para reintentar (sin red, sesión vencida…). */
    data class Queued(val message: String) : UploadOutcome
    /** El servidor la rechazó y no tiene caso reintentar; se borró del teléfono. */
    data class Discarded(val message: String) : UploadOutcome
}

/**
 * Cola local de tomas pendientes, con subida en tres pasos:
 * `POST /api/app/uploads` → `PUT` del CSV a Blob (SAS de 15 min) → `POST …/commit`.
 * El CSV se borra del teléfono en cuanto el servidor confirma (o rechaza) la toma.
 */
class TakeUploader(val directory: File, private val client: ContributionClient) {
    private val mutex = Mutex()
    private val indexFile = File(directory, "queue.json")
    private var queue: MutableList<PendingTake>

    init {
        directory.mkdirs()
        queue = runCatching {
            LisaJson.decodeFromString(ListSerializer(PendingTake.serializer()), indexFile.readText())
        }.getOrDefault(emptyList())
            .filter { it.keypointsFile.endsWith(".csv") && File(directory, it.keypointsFile).exists() }
            .toMutableList()
    }

    val pending: List<PendingTake> get() = synchronized(this) { queue.toList() }

    /** Guarda el CSV de la toma en la cola y la registra. Devuelve su id. */
    fun enqueue(request: UploadRequest, keypointsCsv: ByteArray): String = synchronized(this) {
        val id = UUID.randomUUID().toString()
        val name = "$id.csv"
        val tmp = File(directory, "$name.tmp")
        tmp.writeBytes(keypointsCsv)
        tmp.renameTo(File(directory, name))
        queue += PendingTake(id, request, name, System.currentTimeMillis())
        save()
        id
    }

    /** Sube una toma concreta (la que se acaba de grabar). */
    suspend fun upload(id: String): UploadOutcome = mutex.withLock {
        val take = pending.firstOrNull { it.id == id } ?: return@withLock UploadOutcome.Discarded("La toma ya no está en el teléfono.")
        process(take)
    }

    /** Reintenta todas las pendientes, en orden (para que el número de toma sea correcto). */
    suspend fun uploadAll(): Map<String, UploadOutcome> {
        if (!mutex.tryLock()) return emptyMap()
        try {
            val out = LinkedHashMap<String, UploadOutcome>()
            for (take in pending) {
                val r = process(take)
                out[take.id] = r
                if (r is UploadOutcome.Queued) break // sin red o sin sesión: no tiene caso seguir ahora
            }
            return out
        } finally {
            mutex.unlock()
        }
    }

    fun discard(id: String) = synchronized(this) { queue.firstOrNull { it.id == id }?.let { remove(it) } }

    /** Borra todas las pendientes (al cerrar sesión o retirar la participación). */
    fun discardAll() = synchronized(this) { queue.toList().forEach { remove(it) } }

    private suspend fun process(take: PendingTake): UploadOutcome {
        val points = File(directory, take.keypointsFile)
        return try {
            val ticket = client.startUpload(take.request)
            client.putBlob(points, ticket.keypointsUrl, "text/csv")
            val result = client.commit(ticket.uploadId).copy(uploadId = ticket.uploadId)
            synchronized(this) { remove(take) }
            UploadOutcome.Accepted(result)
        } catch (e: ContributionException) {
            when {
                e.isRetryable -> {
                    update(take.id) { it.copy(attempts = it.attempts + 1, lastError = e.message) }
                    UploadOutcome.Queued(e.message ?: "Se reintentará.")
                }
                // Consentimiento vencido o cuenta en revisión: se conserva hasta que se resuelva.
                e is ContributionException.ConsentRequired || e is ContributionException.Forbidden -> {
                    update(take.id) { it.copy(lastError = e.message) }
                    UploadOutcome.Queued(e.message ?: "")
                }
                else -> {
                    synchronized(this) { remove(take) }
                    UploadOutcome.Discarded(e.message ?: "El servidor no aceptó la toma.")
                }
            }
        } catch (e: Exception) {
            update(take.id) { it.copy(attempts = it.attempts + 1, lastError = e.message) }
            UploadOutcome.Queued("No se pudo enviar. Se reintentará.")
        }
    }

    private fun update(id: String, change: (PendingTake) -> PendingTake) = synchronized(this) {
        val i = queue.indexOfFirst { it.id == id }
        if (i >= 0) { queue[i] = change(queue[i]); save() }
    }

    private fun remove(take: PendingTake) {
        File(directory, take.keypointsFile).delete()
        queue.removeAll { it.id == take.id }
        save()
    }

    private fun save() {
        val tmp = File(directory, "queue.json.tmp")
        tmp.writeText(LisaJson.encodeToString(ListSerializer(PendingTake.serializer()), queue))
        tmp.renameTo(indexFile)
    }
}
