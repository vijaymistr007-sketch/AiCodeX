package com.aicode.feature.agent.presentation.component

import android.text.TextUtils
import android.util.Base64
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.presentation.AgentAttachment
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

internal fun AgentAttachment.isLocalHtml() = !hasExternalSource && !isImage && (
    fileName.substringAfterLast('.', "").lowercase() in setOf("html", "htm") ||
        mimeType.substringBefore(';').trim().equals("text/html", true)
    )

internal const val HtmlPreviewMaxBytes = 2 * 1024 * 1024
internal fun isAllowedHtmlPreviewRequest(isMainFrame: Boolean, url: String): Boolean {
    if (!url.startsWith("data:", ignoreCase = true)) return false
    val mime = url.substringBefore(',').substring(5).substringBefore(';').lowercase()
    return if (isMainFrame) mime == "text/html"
    else mime in setOf("image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp", "image/avif", "image/svg+xml")
}

private data class HtmlSnapshot(val bytes: ByteArray, val source: String, val page: String)

private fun snapshot(path: String): HtmlSnapshot {
    val file = File(path)
    require(file.isAbsolute && file.canonicalFile == file && file.isFile && file.length() <= HtmlPreviewMaxBytes)
    val bytes = Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
        val buffer = ByteArray(file.length().coerceIn(0L, HtmlPreviewMaxBytes.toLong()).toInt() + 1)
        var size = 0
        while (size < buffer.size) {
            val count = input.read(buffer, size, buffer.size - size)
            if (count < 0) break
            size += count
        }
        require(size < buffer.size)
        buffer.copyOf(size)
    }
    val source = bytes.decodeToString()
    val doc = Jsoup.parse(source)
    doc.outputSettings().prettyPrint(false)
    doc.select("script,iframe,frame,object,embed,link,base,meta,portal,input,textarea,select,button[formaction]").remove()
    for (element in doc.allElements) {
        val attributes = element.attributes().iterator()
        while (attributes.hasNext()) {
            val attr = attributes.next()
            val key = attr.key.lowercase()
            if (key.startsWith("on") || key.endsWith("href") || key in blockedAttributes ||
                (key == "src" && !(element.normalName() == "img" && attr.value.startsWith("data:image/")))
            ) attributes.remove()
        }
    }
    // Only the escaped snapshot crosses into the opaque-origin frame. Never supply a workspace base URL.
    val policy = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'"
    doc.head().prependElement("meta").attr("http-equiv", "Content-Security-Policy").attr("content", policy)
    val shell = """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
        <meta http-equiv="x-dns-prefetch-control" content="off">
        <iframe sandbox="" referrerpolicy="no-referrer" style="position:fixed;top:0;left:0;border:0;width:100%;height:100%"
        srcdoc="${TextUtils.htmlEncode(doc.outerHtml())}"></iframe>"""
    return HtmlSnapshot(bytes, source, Base64.encodeToString(shell.toByteArray(), Base64.NO_WRAP))
}

private val blockedAttributes = setOf("action", "formaction", "srcdoc", "srcset", "poster", "ping", "background", "autofocus", "contenteditable")

@Composable
internal fun HtmlAttachment(
    attachment: AgentAttachment,
    actions: (@Composable (() -> Unit) -> Unit)? = null,
    header: @Composable (() -> Unit) -> Unit
) {
    var expanded by if (actions == null) {
        rememberSaveable { mutableStateOf(false) }
    } else {
        remember { mutableStateOf(false) }
    }
    var failed by remember { mutableStateOf(false) }
    val snapshot by produceState<HtmlSnapshot?>(null, attachment.localPath) {
        value = withContext(Dispatchers.IO) { runCatching { snapshot(attachment.localPath) }.getOrNull() }
        failed = value == null
    }
    val data = snapshot
    if (failed) {
        if (actions == null) Text(attachment.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            Text(attachment.fileName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions {}
        }
        Text(stringResource(R.string.chat_html_error), style = MaterialTheme.typography.bodySmall)
        return
    }
    val open = { expanded = true }
    var previewFailed by remember(data?.page) { mutableStateOf(false) }
    Column {
        header(open)
        Box(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(Radius.md)), contentAlignment = Alignment.Center) {
            if (data == null) CircularProgressIndicator()
            else if (!expanded) {
                if (previewFailed) Text(stringResource(R.string.chat_html_render_failed))
                else HtmlSandbox(data.page, Modifier.fillMaxSize()) { previewFailed = true }
                Box(Modifier.matchParentSize().clickable(onClickLabel = stringResource(R.string.chat_attachment_preview, attachment.fileName), onClick = open))
            }
        }
        Text(stringResource(R.string.chat_html_mode), style = MaterialTheme.typography.labelSmall)
    }
    if (expanded && data != null) HtmlViewer(attachment.fileName, data, actions) { expanded = false }
}

@Composable
private fun HtmlViewer(name: String, data: HtmlSnapshot, actions: (@Composable (() -> Unit) -> Unit)?, close: () -> Unit) {
    var source by rememberSaveable { mutableStateOf(false) }
    var renderFailed by remember(data.page) { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    require(uri.scheme == "content")
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(data.bytes) }
                }.isSuccess
            }
            Toast.makeText(context, if (saved) R.string.chat_html_saved else R.string.chat_html_failed, Toast.LENGTH_SHORT).show()
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = close) { Text(stringResource(R.string.common_close)) }
                    Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { source = !source }) {
                        Text(stringResource(if (source) R.string.chat_html_preview else R.string.chat_html_source))
                    }
                    if (actions != null) actions(close)
                    else TextButton(onClick = { save.launch(File(name).name.ifBlank { "page.html" }) }) {
                        Text(stringResource(R.string.common_save))
                    }
                }
                Text(stringResource(R.string.chat_html_mode), Modifier.padding(Spacing.sm), style = MaterialTheme.typography.labelSmall)
                if (source) {
                    val chunks = remember(data) { data.source.chunked(4096) }
                    SelectionContainer {
                        LazyColumn(Modifier.fillMaxSize().padding(Spacing.sm)) {
                            items(chunks) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                } else if (renderFailed) {
                    Text(stringResource(R.string.chat_html_render_failed), Modifier.padding(Spacing.lg))
                } else HtmlSandbox(data.page, Modifier.fillMaxSize()) { renderFailed = true }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun HtmlSandbox(page: String, modifier: Modifier, onLoadFailed: () -> Unit) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                settings.apply {
                    javaScriptEnabled = false
                    javaScriptCanOpenWindowsAutomatically = false
                    allowFileAccess = false
                    allowContentAccess = false
                    allowFileAccessFromFileURLs = false
                    allowUniversalAccessFromFileURLs = false
                    blockNetworkLoads = true
                    domStorageEnabled = false
                    setGeolocationEnabled(false)
                    setSupportMultipleWindows(false)
                }
                setDownloadListener { _, _, _, _, _ -> }
                setOnLongClickListener { true }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun shouldOverrideUrlLoading(view: WebView, url: String) = true
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (isAllowedHtmlPreviewRequest(request.isForMainFrame, request.url.toString())) return null
                        return WebResourceResponse(
                            "text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) onLoadFailed()
                    }
                }
                loadData(page, "text/html; charset=utf-8", "base64")
            }
        },
        onReset = null,
        onRelease = { it.stopLoading(); it.destroy() }
    )
}
