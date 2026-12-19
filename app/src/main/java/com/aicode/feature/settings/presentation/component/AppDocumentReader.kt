package com.aicode.feature.settings.presentation.component

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.presentation.component.MarkdownContent
import com.aicode.feature.agent.presentation.component.MarkdownRenderCache
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class AppDocument(
    val assetPath: String,
    val titleRes: Int,
    val plainText: Boolean = false
)

internal fun manualDocument(languageTag: String): AppDocument = AppDocument(
    if (languageTag.startsWith("en", ignoreCase = true)) "docs/en/guide/overview.md" else "docs/guide/overview.md",
    R.string.settings_user_guide
)

internal fun termsDocument(languageTag: String): AppDocument = AppDocument(
    if (languageTag.startsWith("en", ignoreCase = true)) "docs/en/terms.md" else "docs/terms.md",
    R.string.agreement_terms
)

internal fun privacyDocument(languageTag: String): AppDocument = AppDocument(
    if (languageTag.startsWith("en", ignoreCase = true)) "docs/en/privacy.md" else "docs/privacy.md",
    R.string.agreement_privacy
)

internal fun licenseDocument() = AppDocument("", R.string.about_license, plainText = true)

@Composable
internal fun AppDocumentSection(
    document: AppDocument,
    languageTag: String,
    onNavigate: (AppDocument) -> Unit,
    modifier: Modifier = Modifier
) {
    AppDocumentBody(document, languageTag, onNavigate, modifier)
}

@Composable
internal fun AppDocumentDialog(
    document: AppDocument,
    languageTag: String,
    onNavigate: (AppDocument) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(document.titleRes),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(FeatherIconsClose, contentDescription = stringResource(R.string.common_close))
                    }
                }
                AppDocumentBody(document, languageTag, onNavigate, Modifier.weight(1f))
            }
        }
    }
    BackHandler(onBack = onDismiss)
}

@Composable
private fun AppDocumentBody(
    document: AppDocument,
    languageTag: String,
    onNavigate: (AppDocument) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val defaultUriHandler = LocalUriHandler.current
    val body by produceState<String?>(initialValue = null, document, context) {
        value = withContext(Dispatchers.IO) { readDocument(context, document) }
    }
    val uriHandler = remember(defaultUriHandler, document, languageTag, onNavigate) {
        object : UriHandler {
            override fun openUri(uri: String) {
                val linked = linkedDocument(uri, languageTag)
                if (linked != null) onNavigate(linked)
                else runCatching { defaultUriHandler.openUri(uri) }
            }
        }
    }
    if (body == null) {
        Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            CircularProgressIndicator()
        }
    } else if (document.plainText) {
        SelectionContainer {
            Text(
                body.orEmpty(),
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    } else {
        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
            MarkdownContent(
                text = body.orEmpty(),
                color = MaterialTheme.colorScheme.onBackground,
                modifier = modifier.fillMaxSize().padding(horizontal = Spacing.lg),
                cache = remember(document) { MarkdownRenderCache() },
                lazyScroll = true
            )
        }
    }
}

private fun linkedDocument(uri: String, languageTag: String): AppDocument? {
    val parsed = Uri.parse(uri)
    val host = parsed.host
    if (host != null && host !in setOf("aicode.murk.top", "github.com")) return null
    val path = (parsed.path ?: uri.substringBefore('#').substringBefore('?')).trimEnd('/').ifBlank { "/" }
    return when (path) {
        "/", "/guide", "/guide/overview" -> manualDocument(languageTag)
        "/terms", "/en/terms" -> termsDocument(languageTag)
        "/privacy", "/en/privacy" -> privacyDocument(languageTag)
        else -> {
            val relative = path.removePrefix("/").removePrefix("en/")
            if (relative.startsWith("guide/") || relative.startsWith("advanced/")) {
                val english = languageTag.startsWith("en", ignoreCase = true)
                val localPath = if (english) "docs/en/$relative.md" else "docs/$relative.md"
                AppDocument(localPath, R.string.settings_user_guide)
            } else null
        }
    }
}

private fun readDocument(context: android.content.Context, document: AppDocument): String = try {
    if (document.plainText) {
        val names = context.assets.list("licenses").orEmpty().filter { it.endsWith(".txt") }.sorted()
        buildString {
            append(readAsset(context, "licenses/LICENSE-GPL-3.0.txt"))
            append("\n\n")
            append(readAsset(context, "licenses/NOTICE.txt"))
            names.filterNot { it in setOf("LICENSE-GPL-3.0.txt", "NOTICE.txt") }.forEach { name ->
                append("\n\n")
                append("\n\n===== ")
                append(name)
                append(" =====\n\n")
                append(readAsset(context, "licenses/$name"))
            }
        }
    } else {
        val requested = document.assetPath
        val loaded = runCatching { readAsset(context, requested) }.getOrElse {
            if (!requested.startsWith("docs/en/")) throw it
            readAsset(context, requested.replaceFirst("docs/en/", "docs/"))
        }
        stripSiteMarkup(loaded)
    }
} catch (error: Exception) {
    context.getString(R.string.document_load_failed, error.message.orEmpty())
}

private fun readAsset(context: android.content.Context, path: String): String =
    context.assets.open(path).bufferedReader().use { it.readText() }

private fun stripSiteMarkup(markdown: String): String {
    val withoutFrontMatter = markdown.replace(Regex("(?s)^---\\r?\\n.*?\\r?\\n---\\r?\\n"), "")
    return withoutFrontMatter.lineSequence()
        .filterNot { line -> line.trimStart().startsWith(":::") }
        .joinToString("\n")
}

private val FeatherIconsClose = FeatherIcons.X
