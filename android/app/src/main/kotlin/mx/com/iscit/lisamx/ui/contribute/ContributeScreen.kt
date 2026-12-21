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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import mx.com.iscit.lisamx.core.contribution.ContributorStatus
import mx.com.iscit.lisamx.data.AppConfig
import mx.com.iscit.lisamx.platform.auth.AuthManager
import mx.com.iscit.lisamx.rememberContainer
import mx.com.iscit.lisamx.ui.components.InfoState
import mx.com.iscit.lisamx.ui.components.LisaScaffold
import mx.com.iscit.lisamx.ui.components.PrimaryButton
import mx.com.iscit.lisamx.ui.components.SearchField
import mx.com.iscit.lisamx.ui.components.TakeDots
import mx.com.iscit.lisamx.ui.components.findActivity
import mx.com.iscit.lisamx.ui.components.matchesQuery
import mx.com.iscit.lisamx.ui.theme.Brand

/**
 * «Contribuir con mis señas»: entrar, registrarse (o usar el registro hecho en lisa.iscit.com.mx),
 * grabar palabras del vocabulario, proponer palabras nuevas y administrar lo enviado.
 */
@Composable
fun ContributeScreen(
    onBack: () -> Unit,
    onRecord: (ContributionTarget) -> Unit,
    onPickWord: () -> Unit,
    onSuggest: () -> Unit,
    onMyContribution: () -> Unit,
) {
    val container = rememberContainer()
    val store = container.contributions
    val auth = container.auth
    val scope = rememberCoroutineScope()
    val signedIn = auth.isSignedIn && !auth.needsReauth

    LaunchedEffect(signedIn) { if (signedIn) store.refresh() }
    // Al volver a la app se reintentan las tomas pendientes.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME && store.status == ContributorStatus.ACTIVE) scope.launch { store.refresh() }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    var becomeSigner by rememberSaveable { mutableStateOf(false) }

    LisaScaffold("Contribuir", onBack) { mod ->
        Box(mod) {
            val status = store.status
            when {
                auth.isRestoring -> CircularProgressIndicator(color = Brand.white, modifier = Modifier.align(Alignment.Center))
                !signedIn -> SignInPanel(auth, onSignOut = { scope.launch { store.signOut() } })
                status == ContributorStatus.NOT_REGISTERED -> RegistrationScreen(RegistrationMode.NEW)
                status == ContributorStatus.NEEDS_CONSENT -> RegistrationScreen(RegistrationMode.CONSENT_UPDATE)
                status == ContributorStatus.SUPPORTER_ONLY ->
                    if (becomeSigner) RegistrationScreen(RegistrationMode.BECOME_SIGNER)
                    else InfoState("Te registraste para apoyar con una aportación",
                        "Para grabar señas necesitamos tu consentimiento de uso de tus señas y los términos de contribución.",
                        Icons.Filled.Favorite, "Quiero grabar señas también" to { becomeSigner = true })
                status == ContributorStatus.PENDING -> InfoState("Tu registro está en revisión",
                    "Te avisaremos por correo cuando puedas grabar señas. ¡Gracias por sumarte!", Icons.Filled.HourglassTop)
                status == ContributorStatus.ACTIVE -> ContributorDashboard(onRecord, onPickWord, onSuggest, onMyContribution)
                store.errorMessage != null -> InfoState("No pudimos conectar", store.errorMessage ?: "", Icons.Filled.WifiOff,
                    "Reintentar" to { scope.launch { store.refresh() } })
                else -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Brand.white)
                    Text("Cargando…", color = Brand.muted, modifier = Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun SignInPanel(auth: AuthManager, onSignOut: () -> Unit) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Icon(Icons.Filled.VolunteerActivism, contentDescription = null, tint = Brand.white, modifier = Modifier.padding(top = 24.dp).size(52.dp))
        Text(if (auth.needsReauth) "Confirma tu cuenta" else "Enséñale a LISA con tus señas",
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Brand.white)
        Text(
            if (auth.needsReauth) "Por seguridad, vuelve a entrar para seguir grabando y enviando tus tomas."
            else "Graba tres tomas de cada palabra para que LISA entienda a más personas. Si ya te registraste en lisa.iscit.com.mx, entra con la misma cuenta de Google.",
            color = Brand.muted, textAlign = TextAlign.Center,
        )
        // Siempre visible: si falta lisa.googleServerClientId en local.properties, explica que aún no está configurado.
        PrimaryButton("Continuar con Google", {
            val activity = context.findActivity() ?: return@PrimaryButton
            scope.launch {
                busy = true
                try { auth.signInWithGoogle(activity); error = null }
                catch (e: AuthManager.AuthFailure.Cancelled) { }
                catch (e: Exception) { error = e.message ?: "No se pudo entrar. Intenta de nuevo." }
                finally { busy = false }
            }
        }, Modifier.widthIn(max = 420.dp), icon = Icons.AutoMirrored.Filled.Login, enabled = !busy)
        error?.let { Text(it, color = Brand.red, textAlign = TextAlign.Center) }
        if (auth.isSignedIn) TextButton(onClick = onSignOut) { Text("Cerrar sesión", color = Brand.muted) }
        TextButton(onClick = { uri.openUri(AppConfig.legal("privacidad")) }) {
            Text("Aviso de privacidad", style = MaterialTheme.typography.bodySmall, color = Brand.muted)
        }
    }
}

@Composable
private fun SectionHeader(text: String) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.muted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp))

@Composable
private fun SectionFooter(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = Brand.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))

@Composable
private fun Row56(onClick: (() -> Unit)?, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content,
    )
    HorizontalDivider(color = Brand.stroke, modifier = Modifier.padding(start = 20.dp))
}

@Composable
private fun ContributorDashboard(
    onRecord: (ContributionTarget) -> Unit, onPickWord: () -> Unit, onSuggest: () -> Unit, onMyContribution: () -> Unit,
) {
    val container = rememberContainer()
    val store = container.contributions
    val vocabulary = container.vocabulary
    val scope = rememberCoroutineScope()
    val rules = store.rules
    val summary = store.summary

    PullToRefreshBox(isRefreshing = store.isLoading, onRefresh = { scope.launch { store.refresh() } }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.padding(20.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(store.session?.contributor?.contributorCode ?: "", fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall, color = Brand.muted)
                    Text("${summary.completeLabels} palabras completas · ${summary.totalTakes} tomas",
                        style = MaterialTheme.typography.titleMedium, color = Brand.white)
                    Text("Cada palabra necesita ${rules.minTakesPerLabel} tomas tuyas.",
                        style = MaterialTheme.typography.bodySmall, color = Brand.muted)
                }
            }
            if (store.pending.isNotEmpty()) {
                item { SectionHeader("Tomas por enviar") }
                items(store.pending, key = { "p" + it.id }) { p ->
                    Row56(null) {
                        Column(Modifier.weight(1f)) {
                            Text(p.title, color = Brand.white)
                            Text(p.lastError ?: "Esperando conexión", style = MaterialTheme.typography.bodySmall, color = Brand.muted)
                        }
                        IconButton(onClick = { store.discardPending(p.id) }) { Icon(Icons.Filled.Delete, contentDescription = "Descartar ${p.title}", tint = Brand.red) }
                    }
                }
                item { Row56({ scope.launch { store.retryPending() } }) { Text("Reintentar envío", color = Brand.white, fontWeight = FontWeight.SemiBold) } }
            }

            item { SectionHeader("Mis palabras") }
            items(store.assignments, key = { "a" + it.label }) { a ->
                Row56({ onRecord(ContributionTarget.Word(a.label)) }) {
                    Column(Modifier.weight(1f)) {
                        Text(vocabulary.displayName(a.label), color = Brand.white)
                        // Solo el avance propio; la cobertura por palabra (signantes) vive en /admin.
                        val done = store.myTakes(a.label)
                        Text(if (done >= rules.minTakesPerLabel) "Completa ✓" else "$done de ${rules.minTakesPerLabel} tomas", style = MaterialTheme.typography.bodySmall, color = Brand.muted)
                    }
                    TakeDots(store.myTakes(a.label), rules.minTakesPerLabel)
                }
            }
            item {
                Row56(onPickWord) {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = Brand.white)
                    Text("Buscar otra palabra", color = Brand.white, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Brand.muted)
                }
                SectionFooter("Primero las que dejaste a medias y luego las que más le hacen falta a LISA.")
            }

            item { SectionHeader("Vocabulario nuevo") }
            item {
                Row56(onSuggest) {
                    Icon(Icons.Filled.AddComment, contentDescription = null, tint = Brand.white)
                    Text("Proponer una palabra nueva", color = Brand.white, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Brand.muted)
                }
            }
            items(store.suggestions.filter { it.status == "pending_takes" }, key = { "s" + it.id }) { s ->
                Row56({ onRecord(ContributionTarget.Suggestion(s.id, s.word)) }) {
                    Text(s.word, color = Brand.white, modifier = Modifier.weight(1f))
                    TakeDots(store.myTakesSuggestion(s.id), rules.minTakesPerLabel)
                }
            }

            item { Box(Modifier.padding(top = 20.dp)) }
            item {
                Row56(onMyContribution) {
                    Icon(Icons.Filled.AccountCircle, contentDescription = null, tint = Brand.white)
                    Text("Mi contribución", color = Brand.white, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Brand.muted)
                }
            }
            store.errorMessage?.let { e -> item { Text(e, color = Brand.red, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(20.dp)) } }
            item { Box(Modifier.padding(bottom = 32.dp)) }
        }
    }
}

/** Todo el vocabulario, para grabar una palabra que no está en la lista propuesta. */
@Composable
fun WordPickerScreen(onBack: () -> Unit, onPick: (String) -> Unit) {
    val container = rememberContainer()
    val store = container.contributions
    val vocabulary = container.vocabulary
    var query by rememberSaveable { mutableStateOf("") }
    // Palabras del modelo + palabras aceptadas de la comunidad.
    val ids = vocabulary.entries(container.contracts.labels.labels.map { it.id }).map { it.id }
        .filter { vocabulary.displayName(it).matchesQuery(query) }

    LisaScaffold("Vocabulario", onBack) { mod ->
        Column(mod) {
            SearchField(query, { query = it }, "Buscar palabra")
            LazyColumn {
                items(ids, key = { it }) { label ->
                    val full = store.myTakes(label) >= store.rules.maxTakesPerLabel
                    Row56(if (full) null else ({ onPick(label) })) {
                        Text(vocabulary.displayName(label), color = if (full) Brand.muted else Brand.white, modifier = Modifier.weight(1f))
                        TakeDots(store.myTakes(label), store.rules.minTakesPerLabel)
                    }
                }
            }
        }
    }
}
