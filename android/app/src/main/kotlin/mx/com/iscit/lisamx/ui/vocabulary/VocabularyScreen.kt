package mx.com.iscit.lisamx.ui.vocabulary

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import mx.com.iscit.lisamx.core.contribution.VocabularyEntry
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.ui.components.InfoState
import mx.com.iscit.lisamx.ui.components.LisaScaffold
import mx.com.iscit.lisamx.ui.components.SearchField
import mx.com.iscit.lisamx.ui.components.matchesQuery
import mx.com.iscit.lisamx.ui.theme.Brand

private enum class Filter(val title: String) { ALL("Todas"), RECOGNIZED("Reconoce"), LEARNING("Aprendiendo") }

/**
 * Vocabulario vivo: lo que reconoce el modelo de este teléfono y las palabras que la comunidad está
 * enseñando a LISA. No fija un número: el catálogo crece con cada revisión.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VocabularyScreen(onBack: () -> Unit) {
    val container = rememberContainer()
    val catalog = container.vocabulary
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }

    LaunchedEffect(Unit) { catalog.refresh() }

    val entries = catalog.entries(container.contracts.labels.labels.map { it.id })
    val learningCount = entries.count { it.status == VocabularyEntry.Status.LEARNING }
    val filtered = entries.filter {
        when (filter) {
            Filter.ALL -> true
            Filter.RECOGNIZED -> it.status == VocabularyEntry.Status.RECOGNIZED
            Filter.LEARNING -> it.status == VocabularyEntry.Status.LEARNING
        }
    }.filter { it.displayName.matchesQuery(query) }

    LisaScaffold("Vocabulario", onBack) { mod ->
        Column(mod) {
            SearchField(query, { query = it })
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Filter.entries.forEachIndexed { i, f ->
                    SegmentedButton(selected = filter == f, onClick = { filter = f },
                        shape = SegmentedButtonDefaults.itemShape(i, Filter.entries.size)) { Text(f.title) }
                }
            }
            Text(
                if (learningCount > 0) "Las palabras «Aprendiendo» las propuso la comunidad. LISA las reconocerá cuando juntemos suficientes tomas de distintas personas."
                else "El vocabulario crece con las palabras que propone la comunidad.",
                style = MaterialTheme.typography.bodySmall, color = Brand.muted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            PullToRefreshBox(isRefreshing = catalog.isLoading, onRefresh = { scope.launch { catalog.refresh() } }, modifier = Modifier.fillMaxSize()) {
                if (filtered.isEmpty()) {
                    if (query.isEmpty()) InfoState("Sin palabras aquí todavía", "", Icons.AutoMirrored.Filled.MenuBook)
                    else InfoState("Sin resultados", "No hay señas que coincidan con «$query».", Icons.Filled.SearchOff)
                } else LazyColumn(Modifier.fillMaxSize()) {
                    items(filtered, key = { it.id }) { entry ->
                        VocabularyRow(entry)
                        HorizontalDivider(color = Brand.stroke, modifier = Modifier.padding(start = 20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun VocabularyRow(entry: VocabularyEntry) {
    val description = buildString {
        append(entry.displayName)
        if (entry.status == VocabularyEntry.Status.LEARNING) {
            append(". Aprendiendo")
            if (entry.signers != null && entry.target != null) append(", ${entry.signers} de ${entry.target} signantes")
        } else if (entry.isCommunity) append(". Aportada por la comunidad")
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 8.dp).clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(entry.displayName, color = Brand.white, modifier = Modifier.weight(1f))
        if (entry.status == VocabularyEntry.Status.LEARNING) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Groups, contentDescription = null, tint = Brand.muted, modifier = Modifier.size(16.dp))
                    Text(" Aprendiendo", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Brand.muted)
                }
                entry.progress?.let { p ->
                    LinearProgressIndicator(progress = { p.toFloat() }, color = Brand.red, trackColor = Brand.stroke, modifier = Modifier.width(90.dp))
                }
            }
        } else if (entry.isCommunity) {
            Icon(Icons.Filled.Groups, contentDescription = null, tint = Brand.muted, modifier = Modifier.size(18.dp))
        }
    }
}
