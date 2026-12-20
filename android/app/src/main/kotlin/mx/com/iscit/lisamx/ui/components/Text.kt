package mx.com.iscit.lisamx.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import mx.com.iscit.lisamx.ui.theme.Brand
import java.text.Normalizer

/** Texto con `**negritas**` y `[enlaces](https://…)`, como el Markdown de los textos de iOS. */
fun richText(src: String): AnnotatedString = buildAnnotatedString {
    val pattern = Regex("""\*\*(.+?)\*\*|\[(.+?)]\((https://[^)]+)\)""")
    var last = 0
    for (m in pattern.findAll(src)) {
        append(src.substring(last, m.range.first))
        val bold = m.groups[1]?.value
        if (bold != null) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Brand.white)) { append(bold) }
        } else {
            val link = LinkAnnotation.Url(m.groupValues[3],
                TextLinkStyles(SpanStyle(color = Brand.white, textDecoration = TextDecoration.Underline)))
            withLink(link) { append(m.groupValues[2]) }
        }
        last = m.range.last + 1
    }
    append(src.substring(last))
}

@Composable
fun Paragraph(text: String) {
    Text(richText(text), style = MaterialTheme.typography.bodyLarge, color = Brand.white.copy(alpha = 0.9f))
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Brand.white,
        modifier = modifier.semantics { heading() })
}

@Composable
fun Bullet(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top,
        modifier = Modifier.clearAndSetSemantics { contentDescription = text }) {
        Icon(icon, contentDescription = null, tint = Brand.red, modifier = Modifier.size(24.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Brand.white.copy(alpha = 0.9f))
    }
}

/** Campo de búsqueda ("Buscar seña"). */
@Composable
fun SearchField(query: String, onChange: (String) -> Unit, placeholder: String = "Buscar seña", modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = query, onValueChange = onChange, singleLine = true,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, contentDescription = "Borrar búsqueda") }
        },
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Brand.white, unfocusedBorderColor = Brand.stroke,
            focusedContainerColor = Brand.surface, unfocusedContainerColor = Brand.surface),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** Búsqueda sin distinguir mayúsculas ni acentos (como `.diacriticInsensitive`). */
fun String.folded(): String = Normalizer.normalize(lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
fun String.matchesQuery(q: String): Boolean = q.isBlank() || folded().contains(q.trim().folded())
