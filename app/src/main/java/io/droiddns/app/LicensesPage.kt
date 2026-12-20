package io.droiddns.app

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Document(@StringRes val title: Int, val path: String)

private val gpl = Document(R.string.licenses_heading, "LICENSE")
private val sections = listOf(
    R.string.licenses_group_project to listOf(
        Document(R.string.licenses_app, "licenses/APK-NOTICE.txt"),
        Document(R.string.licenses_overview, "THIRD_PARTY_NOTICES.md"),
        Document(R.string.licenses_apache, "licenses/Apache-2.0.txt")
    ),
    R.string.licenses_group_server to listOf(
        Document(R.string.licenses_server, "engine/THIRD_PARTY.txt"),
        Document(R.string.licenses_extra, "licenses/engine/ADDITIONAL-NOTICES.txt"),
        Document(R.string.licenses_mpl, "licenses/engine/MPL-2.0.txt"),
        Document(R.string.licenses_rubik, "engine/rubik/LICENSE"),
        Document(R.string.licenses_selection, "engine/toggle-selection/LICENSE")
    ),
    R.string.licenses_group_android to listOf(
        Document(R.string.licenses_android, "licenses/android/NOTICES.txt"),
        Document(R.string.licenses_android_guide, "licenses/android/README.md"),
        Document(R.string.licenses_native, "licenses/native/NOTICES.txt"),
        Document(R.string.licenses_origins, "licenses/ORIGINS.md")
    ),
    R.string.licenses_group_reference to listOf(
        Document(R.string.licenses_sources, "licenses/SOURCES.json"),
        Document(R.string.licenses_native_review, "licenses/native/REVIEW.md"),
        Document(R.string.licenses_components, "licenses/engine/COMPONENTS.tsv"),
        Document(R.string.licenses_inventory_server, "engine/DEPENDENCIES.json"),
        Document(R.string.licenses_inventory_android, "licenses/android/inventory.json"),
        Document(R.string.licenses_gradle, "licenses/gradle/NOTICE.txt"),
        Document(R.string.licenses_sha, "licenses/SHA256SUMS")
    )
)
private val documents = (listOf(gpl) + sections.flatMap { it.second }).associateBy { it.path }

@Composable
internal fun LicensesPage(onClose: () -> Unit) {
    // Restore only a known document, never a search term or the text itself.
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val doc = selected?.let { documents[it] }
    val overview = rememberScrollState()
    var searching by remember(doc) { mutableStateOf(false) }
    val back: () -> Unit = {
        when {
            searching -> searching = false
            doc != null -> selected = null
            else -> onClose()
        }
    }
    BackHandler(onBack = back)
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (doc != null) DocumentButton("←", R.string.licenses_back) {
                    selected = null
                }
                Text(appString(doc?.title ?: R.string.licenses),
                    Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
                    style = if (doc == null) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                if (doc != null) TextButton({ searching = !searching }) {
                    Text(appString(if (searching) R.string.licenses_search_end else R.string.licenses_search))
                }
                DocumentButton("×", R.string.close, onClick = onClose)
            }
            if (doc == null) {
                Column(Modifier.verticalScroll(overview).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    LicenseSummary { selected = gpl.path }
                    Text(appString(R.string.licenses_offline), style = MaterialTheme.typography.bodyMedium)
                    sections.forEach { (title, items) ->
                        Text(appString(title), Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Surface(shape = MaterialTheme.shapes.large) {
                            Column {
                                items.forEachIndexed { index, item ->
                                    if (index != 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { selected = item.path }
                                        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(appString(item.title), Modifier.weight(1f))
                                        Text("→", Modifier.padding(start = 12.dp).clearAndSetSemantics {},
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.titleLarge)
                                    }
                                }
                            }
                        }
                    }
                }
            } else key(doc.path) {
                DocumentReader(doc, searching)
            }
        }
    }
}

@Composable
private fun LicenseSummary(read: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_shield), null, Modifier.size(40.dp))
                Column(Modifier.padding(start = 12.dp)) {
                    Text(appString(R.string.brand), style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(appString(R.string.licenses_version, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(appString(R.string.licenses_rights), style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold)
            Text(appString(R.string.licenses_project))
            Text(appString(R.string.licenses_terms))
            Button(read, Modifier.fillMaxWidth()) { Text(appString(R.string.licenses_gpl)) }
        }
    }
}

@Composable
private fun DocumentButton(symbol: String, @StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    val description = appString(label)
    IconButton(onClick, Modifier.semantics { contentDescription = description }, enabled = enabled) {
        Text(symbol, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun DocumentReader(doc: Document, searching: Boolean) {
    val assets = LocalContext.current.assets
    val lines by produceState<List<String>?>(null, doc) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.open("notices/" + doc.path).bufferedReader(Charsets.UTF_8).use { it.readLines() }
            } catch (_: IOException) {
                emptyList()
            }
        }
    }
    val content = lines
    if (content == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    if (content.isEmpty()) {
        Text(appString(R.string.licenses_error), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        return
    }

    // One result per matching line, with all occurrences highlighted in context.
    val scroll = rememberLazyListState()
    var query by remember(searching) { mutableStateOf("") }
    var matches by remember(query) { mutableStateOf<List<Int>?>(null) }
    var current by remember(query) { mutableIntStateOf(0) }
    val term = query.trim()
    LaunchedEffect(query) {
        if (term.isNotEmpty()) matches = withContext(Dispatchers.Default) {
            content.indices.filter { content[it].contains(term, ignoreCase = true) }
        }
    }
    val hits = matches
    val result = hits?.getOrNull(current)
    LaunchedEffect(result) {
        if (result != null) scroll.scrollToItem(result)
    }
    if (searching) {
        val focus = remember { FocusRequester() }
        val manager = LocalFocusManager.current
        val count = hits?.size ?: 0
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { if (it.length <= 160) query = it },
                modifier = Modifier.weight(1f).focusRequester(focus),
                singleLine = true,
                label = {
                    val label = when {
                        hits == null -> appString(R.string.licenses_search_hint)
                        hits.isEmpty() -> appString(R.string.licenses_no_match)
                        else -> appString(R.string.licenses_match, current + 1, count)
                    }
                    Text(label, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { manager.clearFocus() })
            )
            DocumentButton("↑", R.string.licenses_previous, count > 1) {
                manager.clearFocus()
                current = (current + count - 1) % count
            }
            DocumentButton("↓", R.string.licenses_next, count > 1) {
                manager.clearFocus()
                current = (current + 1) % count
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
    val colors = MaterialTheme.colorScheme
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(16.dp)) {
            itemsIndexed(content) { index, line ->
                val marked = buildAnnotatedString {
                    append(line)
                    if (term.isNotEmpty()) {
                        val style = if (index == result) SpanStyle(color = colors.onPrimary, background = colors.primary)
                            else SpanStyle(color = colors.onSurface, background = colors.surfaceVariant)
                        var start = line.indexOf(term, ignoreCase = true)
                        while (start >= 0) {
                            addStyle(style, start, start + term.length)
                            start = line.indexOf(term, start + term.length, ignoreCase = true)
                        }
                    }
                }
                Text(marked, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
