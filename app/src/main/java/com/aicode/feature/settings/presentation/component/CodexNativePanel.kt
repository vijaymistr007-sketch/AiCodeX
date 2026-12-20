package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppTextField
import com.aicode.core.ui.dialogTextFieldColors
import com.aicode.feature.agent.domain.codex.*
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@HiltViewModel
class NativeExtensionsViewModel @Inject constructor(val backend: CodexBackend) : ViewModel()

@Composable
internal fun NativeExtensions(
    page: ExtensionPage,
    onSelect: (ExtensionPage?) -> Unit,
    model: NativeExtensionsViewModel = hiltViewModel()
) {
    val mcp = page == ExtensionPage.Mcp
    val context = LocalContext.current
    val thread = if (mcp) model.backend.compactTarget.collectAsState().value?.threadId else null
    val listFailure = stringResource(R.string.codex_list_retry)
    key(page, thread) {
        val scope = rememberCoroutineScope()
        val browser = LocalUriHandler.current
        var entries by remember { mutableStateOf(emptyList<NativeEntry>()) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var notice by remember { mutableStateOf<String?>(null) }
        var pending by remember { mutableStateOf<NativeEntry?>(null) }
        var testing by remember { mutableStateOf<NativeEntry?>(null) }
        var authorizing by remember { mutableStateOf<NativeEntry?>(null) }
        var limit by remember { mutableIntStateOf(10) }
        fun load(refresh: Boolean, action: ExtensionAction? = null, login: NativeEntry? = null) {
            if (busy) return
            busy = true
            notice = null
            error = null
            scope.launch {
                try {
                    if (action != null) {
                        if (mcp) authorizing = null
                        notice = model.backend.applyExtension(action) { browser.openUri(it) }
                        if (mcp) {
                            authorizing = login
                            return@launch
                        }
                    }
                    entries = model.backend.nativeEntries(page, refresh, thread)
                    authorizing?.let { target ->
                        val current = entries.singleOrNull { it.name == target.name && it.server?.environment == target.server?.environment }
                        if (current?.server?.auth == "oAuth") {
                            notice = context.getString(R.string.cx_mcp_authorized, target.name)
                            authorizing = null
                        } else notice = context.getString(R.string.cx_mcp_auth_pending, target.name)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (action == null) entries = emptyList()
                    error = when {
                        mcp && action != null -> context.getString(R.string.cx_mcp_auth_error)
                        action != null && notice == null -> context.getString(R.string.cx_native_unconfirmed)
                        else -> listFailure
                    }
                } finally {
                    busy = false
                }
            }
        }
        LaunchedEffect(Unit) { load(refresh = page == ExtensionPage.Skills) }
        if (mcp) LifecycleResumeEffect(Unit) {
            if (authorizing != null) load(true)
            onPauseOrDispose { }
        }
        Column(Modifier.fillMaxSize()) {
            ExtensionTabs(mcp, page, onSelect, busy, onRefresh = { load(true) })
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.lg, vertical = Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                if (mcp && thread == null) Text(stringResource(R.string.cx_mcp_thread_hint))
                notice?.let { Text(it) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!busy && error == null && entries.isEmpty()) {
                    Text(stringResource(R.string.cx_native_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (entries.isNotEmpty()) SettingsGroup {
                    entries.take(limit).forEachIndexed { index, item ->
                        if (index > 0) SettingsDivider()
                        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
                            Text(item.name, style = MaterialTheme.typography.titleSmall)
                            Text(item.detail, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (!item.server?.tools.isNullOrEmpty()) {
                                TextButton(modifier = Modifier.align(Alignment.End), enabled = !busy && thread != null,
                                    onClick = { testing = item }) { Text(stringResource(R.string.cx_mcp_test)) }
                            }
                            item.action?.let { action ->
                                TextButton(modifier = Modifier.align(Alignment.End), enabled = !busy,
                                    onClick = { pending = item }) { Text(action.label) }
                            }
                        }
                    }
                }
                if (limit < entries.size) TextButton(onClick = { limit += 10 }) {
                    Text(stringResource(R.string.cx_native_more, limit, entries.size))
                }
            }
        }
        testing?.let { item ->
            NativeToolDialog(model.backend, requireNotNull(thread), item) { testing = null }
        }
        pending?.let { item ->
            val action = requireNotNull(item.action)
            AlertDialog(onDismissRequest = { pending = null },
                title = { Text(stringResource(R.string.cx_native_confirm, action.label, item.name)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(item.detail)
                        if (mcp) Text(stringResource(R.string.cx_mcp_auth_warning))
                        if (action.method == "plugin/install") Text(stringResource(R.string.cx_native_plugin_warning))
                    }
                }, confirmButton = {
                    TextButton(onClick = { pending = null; load(true, action, item) }) { Text(action.label) }
                }, dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.common_cancel)) } })
        }
    }
}

@Composable
private fun NativeToolDialog(backend: CodexBackend, thread: String, item: NativeEntry, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val server = requireNotNull(item.server)
    var selected by remember { mutableStateOf<NativeMcpTool?>(null) }
    var input by remember { mutableStateOf("{}") }
    val unconfirmedResult = stringResource(R.string.codex_tool_result_unconfirmed)
    var confirmedArgs by remember { mutableStateOf<JsonObject?>(null) }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val tool = selected
    val args = confirmedArgs
    val parsed = remember(input) { runCatching { Json.parseToJsonElement(input) as? JsonObject }.getOrNull() }
    AlertDialog(
        onDismissRequest = { if (!running) close() },
        title = { Text(stringResource(when {
            running -> R.string.cx_mcp_calling
            result != null -> R.string.cx_mcp_result
            args != null -> R.string.cx_mcp_confirm_call
            tool != null -> R.string.cx_mcp_enter_args
            else -> R.string.cx_mcp_select_tool
        })) },
        text = {
            key(tool, args, result) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Text(item.name)
                    Text(item.detail, style = MaterialTheme.typography.bodySmall)
                    if (tool != null) Text(tool.name, style = MaterialTheme.typography.titleSmall)
                    when {
                        running -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        result != null -> Text(result.orEmpty())
                        tool == null -> server.tools.forEach { candidate ->
                            TextButton(onClick = { selected = candidate }) { Text(candidate.name) }
                        }
                        args != null -> {
                            Text(stringResource(R.string.cx_mcp_thread, thread))
                            Text(stringResource(R.string.cx_mcp_call_warning), color = MaterialTheme.colorScheme.error)
                            Text(args.toString())
                        }
                        else -> {
                            if (tool.description.isNotBlank()) Text(tool.description)
                            Text(stringResource(R.string.cx_mcp_schema, tool.schema))
                            AppTextField(input, { input = it }, label = stringResource(R.string.cx_mcp_json),
                                isError = parsed == null, singleLine = false, minLines = 3, colors = dialogTextFieldColors())
                            if (parsed == null) Text(stringResource(R.string.cx_mcp_invalid_json), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                running -> Unit
                result != null -> TextButton(onClick = close) { Text(stringResource(R.string.common_close)) }
                tool != null && args != null -> TextButton(onClick = {
                    if (!running && confirmedArgs != null) {
                        running = true
                        confirmedArgs = null
                        scope.launch {
                            try {
                                result = backend.testNativeTool(thread, item, tool, args)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                result = unconfirmedResult
                            } finally {
                                running = false
                            }
                        }
                    }
                }) { Text(stringResource(R.string.cx_mcp_call)) }
                tool != null -> TextButton(enabled = parsed != null, onClick = { confirmedArgs = parsed }) {
                    Text(stringResource(R.string.cx_mcp_review))
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (!running && result == null) TextButton(onClick = {
                when {
                    args != null -> confirmedArgs = null
                    tool != null -> { selected = null; input = "{}" }
                    else -> close()
                }
            }) { Text(stringResource(if (tool == null) R.string.common_cancel else R.string.common_back)) }
        }
    )
}
