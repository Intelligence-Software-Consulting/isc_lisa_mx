package mx.com.iscit.lisamx.ui.practice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.ui.components.InfoState
import mx.com.iscit.lisamx.ui.components.LisaScaffold
import mx.com.iscit.lisamx.ui.components.SearchField
import mx.com.iscit.lisamx.ui.components.matchesQuery
import mx.com.iscit.lisamx.ui.theme.Brand
import java.text.Collator
import java.util.Locale

/**
 * «Practica una seña»: eliges una palabra, la signas y LISA te dice si la reconoció.
 * Verificar una sola palabra es mucho más fácil para el modelo que adivinar entre todas.
 */
@Composable
fun PracticeScreen(onBack: () -> Unit, onPick: (labelIndex: Int) -> Unit) {
    val contracts = rememberContainer().contracts
    var query by rememberSaveable { mutableStateOf("") }
    val all = remember(contracts) {
        val c = Collator.getInstance(Locale.forLanguageTag("es-MX"))
        contracts.labels.labels.sortedWith { a, b -> c.compare(a.displayName, b.displayName) }
    }
    val filtered = all.filter { it.displayName.matchesQuery(query) }

    LisaScaffold("Practica una seña", onBack) { mod ->
        Column(mod) {
            SearchField(query, { query = it })
            if (filtered.isEmpty()) {
                InfoState("Sin resultados", "No hay señas que coincidan con «$query».", Icons.Filled.SearchOff)
            } else LazyColumn {
                item {
                    Text("Elige una palabra y sígnala frente a la cámara. LISA te dirá si la reconoció.",
                        style = MaterialTheme.typography.bodyMedium, color = Brand.muted,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                }
                items(filtered, key = { it.index }) { label ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onPick(label.index) }
                            .semantics { onClick(label = "Abre la cámara para practicar esta seña") { onPick(label.index); true } }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label.displayName, color = Brand.white, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.CenterFocusWeak, contentDescription = null, tint = Brand.muted)
                    }
                    HorizontalDivider(color = Brand.stroke, modifier = Modifier.padding(start = 20.dp))
                }
            }
        }
    }
}
