package com.aicode.feature.agent.presentation.component

import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.presentation.AgentAttachment
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode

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

private class HtmlSnapshot(val bytes: ByteArray, val source: String, val page: String)

// WebView 首帧可能在挂载期间被挂起。沿用原生帧 ID，收到首个原生帧后恢复浏览器调度。
private const val PreviewFrameBootstrap = """
    (() => {
        document.currentScript.remove();
        const request = window.requestAnimationFrame;
        const cancel = window.cancelAnimationFrame;
        const timers = new Map();
        let ready = false;
        function release(id) {
            clearTimeout(timers.get(id));
            timers.delete(id);
            if (ready && !timers.size) {
                if (window.requestAnimationFrame === schedule) window.requestAnimationFrame = request;
                if (window.cancelAnimationFrame === stop) window.cancelAnimationFrame = cancel;
            }
        }
        function schedule(callback) {
            if (ready || typeof callback !== 'function') return request.call(window, callback);
            const id = request.call(window, time => {
                if (!timers.has(id)) return;
                ready = true;
                release(id);
                callback.call(window, time);
            });
            timers.set(id, setTimeout(() => {
                stop(id);
                callback.call(window, performance.now());
            }, 250));
            return id;
        }
        function stop(id) {
            release(id);
            cancel.call(window, id);
        }
        window.requestAnimationFrame = schedule;
        window.cancelAnimationFrame = stop;
    })();
"""

internal fun htmlPreviewDocument(source: String): String {
    val doc = Jsoup.parse(source)
    doc.outputSettings().prettyPrint(false)
    doc.select("iframe,frame,object,embed,link,base,meta[http-equiv],portal,script[src]").remove()
    // Android WebView can drop sibling SVG nodes when a parent uses a filter URL.
    doc.select("svg[filter], svg [filter]").removeAttr("filter")
    val policy = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; " +
        "font-src data:; media-src data: blob:; connect-src 'none'; worker-src 'none'; frame-src 'none'; base-uri 'none'; form-action 'none'"
    doc.head().prependElement("script").appendChild(DataNode(PreviewFrameBootstrap))
    doc.head().prependElement("meta").attr("http-equiv", "Content-Security-Policy").attr("content", policy)
    // The source must stay inside srcdoc, even if a script contains quotes or closing iframe tags.
    val escaped = doc.outerHtml().replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
    return """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
        <meta http-equiv="x-dns-prefetch-control" content="off"><meta name="referrer" content="no-referrer">
        <iframe sandbox="allow-scripts" referrerpolicy="no-referrer" style="position:fixed;inset:0;border:0;width:100%;height:100%"
        srcdoc="$escaped"></iframe>"""
}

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
    return HtmlSnapshot(bytes, source, htmlPreviewDocument(source))
}

@Composable
internal fun ChatHtmlViewer(attachment: AgentAttachment, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var data by remember(attachment) { mutableStateOf<HtmlSnapshot?>(null) }
    LaunchedEffect(attachment) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val copy = copyLinkedHtml(context, attachment)
                try {
                    snapshot(copy.path)
                } finally {
                    copy.delete()
                    copy.parentFile?.delete()
                }
            }.getOrNull()
        }
        if (loaded == null) {
            Toast.makeText(context, R.string.chat_html_error, Toast.LENGTH_SHORT).show()
            onDismiss()
        } else data = loaded
    }
    data?.let { HtmlViewer(attachment.fileName, it, null, onDismiss) }
}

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
    var running by remember(data) { mutableStateOf(false) }
    val open = { running = false; expanded = true }
    var previewFailed by remember(data, running) { mutableStateOf(false) }
    var scriptError by remember(data, running) { mutableStateOf(false) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visible = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    Column {
        header(open)
        Box(Modifier.fillMaxWidth().height(if (running) 320.dp else 180.dp).clip(RoundedCornerShape(Radius.md)), contentAlignment = Alignment.Center) {
            if (data == null) CircularProgressIndicator()
            else if (!expanded && visible) {
                if (previewFailed) Text(stringResource(R.string.chat_html_render_failed))
                else key(data, running) {
                    HtmlSandbox(data.page, running, Modifier.fillMaxSize(), { scriptError = true }) { previewFailed = true }
                }
                if (!running) Box(Modifier.matchParentSize().clickable(
                    onClickLabel = stringResource(R.string.chat_html_run), onClick = { running = true }))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(if (running) R.string.chat_html_mode else R.string.chat_html_ready),
                Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
            TextButton(enabled = data != null, onClick = { running = !running }) {
                Text(stringResource(if (running) R.string.chat_html_stop else R.string.chat_html_run))
            }
            TextButton(enabled = data != null, onClick = open) { Text(stringResource(R.string.chat_html_expand)) }
        }
        if (scriptError) Text(stringResource(R.string.chat_html_script_error), style = MaterialTheme.typography.bodySmall)
    }
    if (expanded && data != null) HtmlViewer(attachment.fileName, data, actions) { expanded = false }
}

@Composable
private fun HtmlViewer(name: String, data: HtmlSnapshot, actions: (@Composable (() -> Unit) -> Unit)?, close: () -> Unit) {
    var source by rememberSaveable { mutableStateOf(false) }
    var renderFailed by remember(data, source) { mutableStateOf(false) }
    var scriptError by remember(data, source) { mutableStateOf(false) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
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
                if (!source) Text(stringResource(if (scriptError) R.string.chat_html_script_error else R.string.chat_html_mode),
                    Modifier.padding(Spacing.sm), style = MaterialTheme.typography.labelSmall)
                if (source) {
                    val chunks = remember(data) { data.source.chunked(4096) }
                    SelectionContainer {
                        LazyColumn(Modifier.fillMaxSize().padding(Spacing.sm)) {
                            items(chunks) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                } else if (renderFailed) {
                    Text(stringResource(R.string.chat_html_render_failed), Modifier.padding(Spacing.lg))
                } else if (lifecycle.isAtLeast(Lifecycle.State.STARTED)) {
                    key(data) { HtmlSandbox(data.page, true, Modifier.fillMaxSize(), { scriptError = true }) { renderFailed = true } }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun HtmlSandbox(page: String, runScripts: Boolean, modifier: Modifier, onScriptError: () -> Unit, onLoadFailed: () -> Unit) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                settings.apply {
                    javaScriptEnabled = runScripts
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
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        if (runScripts && message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) onScriptError()
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        onLoadFailed()
                        return true
                    }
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
                // A fresh secure context keeps local paths and browser session origins out of the page.
                loadDataWithBaseURL("https://${UUID.randomUUID()}.invalid/", page, "text/html", "UTF-8", null)
            }
        },
        onReset = null,
        onRelease = { it.destroy() }
    )
}
