package mx.com.iscit.lisamx.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import mx.com.iscit.lisamx.core.contribution.AppSession
import mx.com.iscit.lisamx.core.contribution.Assignment
import mx.com.iscit.lisamx.core.contribution.ContributedClip
import mx.com.iscit.lisamx.core.contribution.ContributionClient
import mx.com.iscit.lisamx.core.contribution.ContributionException
import mx.com.iscit.lisamx.core.contribution.ContributionRules
import mx.com.iscit.lisamx.core.contribution.ContributionSummary
import mx.com.iscit.lisamx.core.contribution.ContributorStatus
import mx.com.iscit.lisamx.core.contribution.PendingTake
import mx.com.iscit.lisamx.core.contribution.RegistrationForm
import mx.com.iscit.lisamx.core.contribution.SuggestionCreated
import mx.com.iscit.lisamx.core.contribution.TakeUploader
import mx.com.iscit.lisamx.core.contribution.UploadOutcome
import mx.com.iscit.lisamx.core.contribution.UploadRequest
import mx.com.iscit.lisamx.core.contribution.WordSuggestion
import mx.com.iscit.lisamx.platform.auth.AuthManager
import java.io.File

/** Estado de la contribución: sesión, registro, palabras, clips y cola de subida. Réplica de `ContributionStore.swift`. */
class ContributionStore(context: Context, val auth: AuthManager) {
    val client = ContributionClient(AppConfig.apiBaseUrl) { auth.idToken() }
    val uploader = TakeUploader(File(context.filesDir, "ContribucionesPendientes"), client)

    var session by mutableStateOf<AppSession?>(null); private set
    var assignments by mutableStateOf<List<Assignment>>(emptyList()); private set
    var clips by mutableStateOf<List<ContributedClip>>(emptyList()); private set
    var suggestions by mutableStateOf<List<WordSuggestion>>(emptyList()); private set
    var pending by mutableStateOf<List<PendingTake>>(emptyList()); private set
    var isLoading by mutableStateOf(false); private set
    var errorMessage by mutableStateOf<String?>(null)

    val rules: ContributionRules get() = session?.rules ?: ContributionRules.V1
    val status: ContributorStatus? get() = session?.let { ContributorStatus.of(it.contributor, it.rules) }
    val summary: ContributionSummary get() = ContributionSummary.of(clips, rules.minTakesPerLabel)

    /** Sesión y, si la persona ya puede grabar, sus palabras, clips y propuestas. */
    suspend fun refresh() {
        if (!auth.isSignedIn) return
        isLoading = true
        try {
            session = client.session()
            errorMessage = null
            if (status == ContributorStatus.ACTIVE) coroutineScope {
                val a = async { client.assignments(12) }
                val c = async { client.clips() }
                val s = async { runCatching { client.suggestions() }.getOrDefault(emptyList()) }
                assignments = a.await().assignments
                clips = c.await()
                suggestions = s.await()
                retryPending()
            }
        } catch (e: Exception) {
            handle(e)
        } finally {
            isLoading = false
        }
        pending = uploader.pending
    }

    suspend fun register(form: RegistrationForm): Boolean = try {
        client.register(form.body(rules.consentVersion))
        refresh()
        true
    } catch (e: Exception) {
        handle(e); false
    }

    fun myTakes(label: String): Int = summary.takesByLabel[label] ?: 0
    fun myTakesSuggestion(id: String): Int = summary.takesBySuggestion[id] ?: 0

    /** Envía una toma: solo su CSV de puntos (nunca video). */
    suspend fun submit(request: UploadRequest, keypointsCsv: ByteArray): UploadOutcome {
        val id = try {
            withContext(Dispatchers.IO) { uploader.enqueue(request, keypointsCsv) }
        } catch (e: Exception) {
            return UploadOutcome.Discarded("No se pudo guardar la toma en el teléfono.")
        }
        val outcome = uploader.upload(id)
        if (outcome is UploadOutcome.Accepted) {
            val r = outcome.result
            clips = clips + ContributedClip(r.uploadId ?: id, request.kind, request.label, request.suggestionId, r.take, null)
        }
        pending = uploader.pending
        return outcome
    }

    suspend fun retryPending() {
        val results = uploader.uploadAll()
        if (results.values.any { it is UploadOutcome.Accepted }) clips = runCatching { client.clips() }.getOrDefault(clips)
        pending = uploader.pending
    }

    fun discardPending(id: String) {
        uploader.discard(id)
        pending = uploader.pending
    }

    suspend fun deleteClip(clip: ContributedClip) {
        try {
            client.deleteClip(clip.id)
            clips = clips.filterNot { it.id == clip.id }
        } catch (e: Exception) { handle(e) }
    }

    suspend fun suggest(word: String, meaning: String, region: String): SuggestionCreated {
        val r = client.suggest(word, meaning, region)
        suggestions = listOf(WordSuggestion(r.suggestionId, word, "pending_takes", null)) + suggestions
        return r
    }

    /** Elimina la cuenta: el servidor borra clips, conteo y registro; en el teléfono, las tomas pendientes y la sesión. */
    suspend fun revoke(): Boolean = try {
        client.revoke()
        uploader.discardAll()
        auth.signOut()
        reset()
        true
    } catch (e: Exception) {
        handle(e); false
    }

    suspend fun signOut() {
        uploader.discardAll()
        auth.signOut()
        reset()
    }

    private fun reset() {
        session = null; assignments = emptyList(); clips = emptyList(); suggestions = emptyList(); pending = emptyList()
    }

    fun handle(e: Throwable) {
        if (e is ContributionException.Unauthorized) auth.needsReauth = true
        if (e is AuthManager.AuthFailure.ReauthRequired) { auth.needsReauth = true; return }
        errorMessage = e.message ?: "Ocurrió un error. Intenta de nuevo."
    }
}
