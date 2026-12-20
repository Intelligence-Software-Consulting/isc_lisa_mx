package mx.com.iscit.lisamx.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mx.com.iscit.lisamx.core.contract.LisaJson
import mx.com.iscit.lisamx.core.contribution.ContributionClient
import mx.com.iscit.lisamx.core.contribution.ContributionException
import mx.com.iscit.lisamx.core.contribution.VocabularyCatalog
import mx.com.iscit.lisamx.core.contribution.VocabularyEntry
import mx.com.iscit.lisamx.core.contribution.VocabularyMerge
import java.io.File

/**
 * Vocabulario que muestra la app: las palabras del modelo instalado más las que la comunidad
 * propuso y el equipo aceptó. Copia local para verlo sin conexión. Réplica de `VocabularyCatalogStore.swift`.
 */
class VocabularyCatalogStore(context: Context, baseUrl: String = AppConfig.apiBaseUrl) {
    // El catálogo es público: nunca se pide token.
    private val client = ContributionClient(baseUrl) { throw ContributionException.Unauthorized("Sin sesión") }
    private val cacheFile = File(context.cacheDir, "vocabulary_catalog.json")

    var catalog by mutableStateOf<VocabularyCatalog?>(null)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    init {
        catalog = runCatching { LisaJson.decodeFromString(VocabularyCatalog.serializer(), cacheFile.readText()) }.getOrNull()
    }

    fun entries(modelLabels: List<String>): List<VocabularyEntry> = VocabularyMerge.entries(modelLabels, catalog)

    /** Ids de palabras aceptadas de la comunidad (para saber si una propuesta ya existe). */
    val communityIds: Set<String> get() = catalog?.words.orEmpty().filter { it.source == "community" }.map { it.id }.toSet()

    /** Nombre visible de una palabra (con acentos y mayúsculas si viene de la comunidad). */
    fun displayName(id: String): String = catalog?.words?.firstOrNull { it.id == id }?.word ?: id.replace('_', ' ')

    suspend fun refresh() {
        if (isLoading) return
        isLoading = true
        try {
            val c = client.catalog()
            catalog = c
            lastError = null
            withContext(Dispatchers.IO) {
                runCatching { cacheFile.writeText(LisaJson.encodeToString(VocabularyCatalog.serializer(), c)) }
            }
        } catch (e: Exception) {
            lastError = (e as? ContributionException)?.message ?: "No se pudo actualizar el vocabulario."
        } finally {
            isLoading = false
        }
    }
}
