package io.droiddns.app

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

// Android dialogs create a separate composition and replace LocalContext with
// the system locale. Our resources must follow the phone owner's choice there too.
private val LocalAppResources = staticCompositionLocalOf<Resources> { error("Missing language") }

@Composable
@ReadOnlyComposable
internal fun appString(@StringRes id: Int, vararg args: Any): String {
    val resources = LocalAppResources.current
    return if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
}

@Composable
internal fun LocalizedTheme(colors: ColorScheme, content: @Composable (AppLanguage, () -> Unit) -> Unit) {
    MaterialTheme(colorScheme = colors) { LanguageGate(content) }
}

/** Select before account creation, permissions or network checks. Keep the
 * dashboard composed while changing languages so a live session isn't reset. */
@Composable
private fun LanguageGate(content: @Composable (AppLanguage, () -> Unit) -> Unit) {
    val context = LocalContext.current
    val current by LanguageStore.current.collectAsState()
    var loaded by remember { mutableStateOf(current != null) }
    var editing by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { LanguageStore.load(context) }
        loaded = true
    }
    val choose: (AppLanguage) -> Unit = { choice ->
        if (!writing) {
            writing = true
            failed = false
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { LanguageStore.choose(context, choice) }
                    editing = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    writing = false
                }
            }
        }
    }
    val language = current
    val base = LocalConfiguration.current
    val config = remember(base, language) { (language ?: AppLanguage.ENGLISH).configuration(base) }
    val localized = remember(context, config) { context.createConfigurationContext(config).resources }
    CompositionLocalProvider(
        LocalAppResources provides localized, LocalConfiguration provides config,
        LocalLayoutDirection provides LayoutDirection.Ltr
    ) {
        if (language == null) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                if (loaded) WelcomeLanguages(writing, failed, choose)
            }
        } else {
            content(language) { failed = false; editing = true }
            if (editing) {
                AlertDialog(
                    onDismissRequest = { if (!writing) editing = false },
                    title = { Text(appString(R.string.language)) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(appString(R.string.language_hint))
                            Choices(language, writing, failed, choose)
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        TextButton({ editing = false }, enabled = !writing) {
                            Text(appString(R.string.setup_cancel))
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun WelcomeLanguages(writing: Boolean, failed: Boolean, choose: (AppLanguage) -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp)) {
            Image(painterResource(R.drawable.ic_shield), null, Modifier.size(64.dp))
            Spacer(Modifier.height(20.dp))
            Text(appString(R.string.brand), style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(28.dp))
            Text(appString(R.string.language_prompt), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(18.dp))
            Choices(null, writing, failed, choose)
            Spacer(Modifier.height(16.dp))
            Text(appString(R.string.language_scope), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Choices(
    selected: AppLanguage?, writing: Boolean, failed: Boolean, choose: (AppLanguage) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppLanguage.entries.forEach { language ->
            val active = language == selected
            FilledTonalButton(
                onClick = { choose(language) },
                enabled = !writing,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.primary
                ),
                shape = MaterialTheme.shapes.large,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp).semantics {
                    if (selected != null) this.selected = active
                }
            ) {
                Text(appString(language.label), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(if (active) "✓" else "→", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.clearAndSetSemantics {})
            }
        }
        if (failed) Text(appString(if (selected == null) R.string.language_failed else R.string.language_update), color = MaterialTheme.colorScheme.error)
    }
}
