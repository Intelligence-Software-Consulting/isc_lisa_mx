package mx.com.iscit.lisamx.ui.contribute

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import mx.com.iscit.lisamx.core.contribution.ClipKind
import mx.com.iscit.lisamx.core.contribution.ContributedClip
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.ui.components.LisaScaffold
import mx.com.iscit.lisamx.ui.components.PrimaryButton
import mx.com.iscit.lisamx.ui.components.SecondaryButton
import mx.com.iscit.lisamx.ui.theme.Brand
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** Clips enviados (con borrado uno a uno), propuestas, cerrar sesión y retirar la participación. */
@Composable
fun MyContributionScreen(onBack: () -> Unit, onLeft: () -> Unit) {
    val store = rememberContainer().contributions
    val scope = rememberCoroutineScope()
    var confirmRevoke by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<ContributedClip?>(null) }
    var working by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }

    val collator = remember { Collator.getInstance(Locale.forLanguageTag("es-MX")) }
    val groups = store.clips.groupBy { c ->
        if (c.kind == ClipKind.SUGGESTION) store.suggestions.firstOrNull { it.id == c.suggestionId }?.word ?: c.suggestionId ?: "propuesta"
        else c.label ?: ""
    }.toSortedMap { a, b -> collator.compare(a, b) }

    LisaScaffold("Mi contribución", onBack) { mod ->
        LazyColumn(mod) {
            item {
                Value("Código de contribuyente", store.session?.contributor?.contributorCode ?: "")
                Value("Tomas enviadas", "${store.summary.totalTakes}")
                Value("Palabras completas", "${store.summary.completeLabels}")
            }
            item { Header("Mis tomas") }
            if (store.clips.isEmpty()) item { Text("Aún no has enviado tomas.", color = Brand.muted, modifier = Modifier.padding(20.dp)) }
            groups.forEach { (name, clips) ->
                val open = name in expanded
                item(key = "g$name") {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { expanded = if (open) expanded - name else expanded + name }
                        .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("$name · ${clips.size} toma(s)", color = Brand.white, modifier = Modifier.weight(1f))
                        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = if (open) "Ocultar" else "Mostrar", tint = Brand.muted)
                    }
                    HorizontalDivider(color = Brand.stroke, modifier = Modifier.padding(start = 20.dp))
                }
                if (open) items(clips.sortedBy { it.take ?: 0 }, key = { "c" + it.id }) { c ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 36.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Toma ${c.take ?: 0}", color = Brand.white, modifier = Modifier.weight(1f))
                        IconButton(onClick = { confirmDelete = c }) { Icon(Icons.Filled.Delete, contentDescription = "Borrar toma ${c.take ?: 0} de $name", tint = Brand.red) }
                    }
                }
            }
            item { Footer("Toca el bote para borrar una toma del servidor.") }

            if (store.suggestions.isNotEmpty()) {
                item { Header("Mis propuestas") }
                items(store.suggestions, key = { "s" + it.id }) { s -> Value(s.word, s.statusText) }
            }
            item {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SecondaryButton("Cerrar sesión", { confirmSignOut = true })
                    SecondaryButton("Retirar mi participación", { confirmRevoke = true }, enabled = !working)
                    Text("Al retirarte borramos tus tomas y tu registro de inmediato; las copias de respaldo se eliminan en un máximo de 30 días. Los modelos ya publicados no se pueden modificar.",
                        style = MaterialTheme.typography.bodySmall, color = Brand.muted)
                    store.errorMessage?.let { Text(it, color = Brand.red, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }

    confirmDelete?.let { c ->
        AlertDialog(onDismissRequest = { confirmDelete = null },
            title = { Text("¿Borrar esta toma?") },
            text = { Text("Se borra del servidor y deja de contar.") },
            confirmButton = { TextButton(onClick = { confirmDelete = null; scope.launch { store.deleteClip(c) } }) { Text("Borrar", color = Brand.red) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } })
    }
    if (confirmRevoke) AlertDialog(onDismissRequest = { confirmRevoke = false },
        title = { Text("¿Retirar tu participación?") },
        text = { Text("Se borran todas tus tomas, tu conteo y tu registro. No se puede deshacer.") },
        confirmButton = {
            TextButton(onClick = {
                confirmRevoke = false
                scope.launch { working = true; if (store.revoke()) onLeft(); working = false }
            }) { Text("Retirar y borrar mis tomas", color = Brand.red) }
        },
        dismissButton = { TextButton(onClick = { confirmRevoke = false }) { Text("Cancelar") } })
    if (confirmSignOut) AlertDialog(onDismissRequest = { confirmSignOut = false },
        title = { Text("¿Cerrar sesión?") },
        text = { Text(if (store.pending.isEmpty()) "Tus tomas enviadas se conservan." else "Las ${store.pending.size} toma(s) que aún no se envían se borrarán del teléfono.") },
        confirmButton = { TextButton(onClick = { confirmSignOut = false; scope.launch { store.signOut(); onLeft() } }) { Text("Cerrar sesión", color = Brand.red) } },
        dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancelar") } })
}

@Composable
private fun Header(text: String) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.muted, modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 6.dp))

@Composable
private fun Footer(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = Brand.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))

@Composable
private fun Value(title: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Brand.white, modifier = Modifier.weight(1f))
        Text(value, color = Brand.muted)
    }
    HorizontalDivider(color = Brand.stroke, modifier = Modifier.padding(start = 20.dp))
}

/** Mismo criterio que `slugify` en la API para avisar antes de enviar. */
fun slugify(s: String): String =
    Normalizer.normalize(s.lowercase(Locale.forLanguageTag("es-MX")), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("_")

/** Proponer vocabulario nuevo: palabra, significado y región; después se graban las tomas. */
@Composable
fun SuggestWordScreen(onBack: () -> Unit, onRecord: (ContributionTarget) -> Unit) {
    val container = rememberContainer()
    val store = container.contributions
    val vocabulary = container.vocabulary
    val scope = rememberCoroutineScope()
    var word by rememberSaveable { mutableStateOf("") }
    var meaning by rememberSaveable { mutableStateOf("") }
    var region by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var existing by remember { mutableStateOf<String?>(null) }

    val colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Brand.white, unfocusedBorderColor = Brand.stroke)
    LisaScaffold("Proponer palabra", onBack) { mod ->
        Column(mod.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(word, { word = it }, label = { Text("Palabra") }, singleLine = true, colors = colors,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(meaning, { meaning = it }, label = { Text("Qué significa") }, minLines = 2, maxLines = 4, colors = colors, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(region, { region = it }, label = { Text("Dónde se usa (región o contexto)") }, singleLine = true, colors = colors, modifier = Modifier.fillMaxWidth())
            Text("Después grabarás ${store.rules.minTakesPerLabel} tomas de la seña. El equipo revisa cada propuesta antes de agregarla.",
                style = MaterialTheme.typography.bodySmall, color = Brand.muted)
            existing?.let { id ->
                Text("«${vocabulary.displayName(id)}» ya está en el vocabulario.", color = Brand.white, fontWeight = FontWeight.SemiBold)
                SecondaryButton("Grabar «${vocabulary.displayName(id)}»", { onRecord(ContributionTarget.Word(id)) })
            }
            error?.let { Text(it, color = Brand.red) }
            PrimaryButton(if (sending) "Enviando…" else "Proponer y grabar", {
                val w = word.trim()
                val s = slugify(w)
                if (container.contracts.labels.labels.any { it.id == s } || s in vocabulary.communityIds) { existing = s; return@PrimaryButton }
                existing = null
                scope.launch {
                    sending = true
                    try {
                        val r = store.suggest(w, meaning, region)
                        onRecord(ContributionTarget.Suggestion(r.suggestionId, w))
                    } catch (e: Exception) {
                        error = e.message ?: "No se pudo enviar la propuesta."
                    } finally { sending = false }
                }
            }, enabled = !sending && word.trim().length >= 2)
            Box(Modifier.padding(bottom = 24.dp))
        }
    }
}
