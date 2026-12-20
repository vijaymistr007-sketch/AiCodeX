package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aicode.R
import androidx.compose.ui.platform.LocalUriHandler
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.domain.codex.*
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@HiltViewModel
class NativeExtensionsViewModel @Inject constructor(val backend: CodexBackend) : ViewModel()

@Composable
internal fun NativeExtensions(mcp: Boolean, model: NativeExtensionsViewModel = hiltViewModel()) {
    var page by remember(mcp) { mutableStateOf(if (mcp) ExtensionPage.Mcp else ExtensionPage.Skills) }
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
                            notice = "${target.name} 已通过 OAuth 授权。"
                            authorizing = null
                        } else notice = "尚未确认 ${target.name} 的授权，请完成浏览器操作后刷新。"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (action == null) entries = emptyList()
                    error = when {
                        mcp && action != null -> "无法启动 OAuth，请检查服务配置、HTTPS 授权地址和浏览器。"
                        action != null && notice == null -> "操作未确认，请刷新状态后重试。"
                        else -> listFailure
                    }
                } finally {
                    busy = false
                }
            }
        }
        LaunchedEffect(Unit) { load(false) }
        if (mcp) LifecycleResumeEffect(Unit) {
            if (authorizing != null) load(true)
            onPauseOrDispose { }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (mcp) page.label else "Codex 原生扩展", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(enabled = !busy, onClick = { load(true) }) { Text("刷新") }
        }
        if (!mcp) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            listOf(ExtensionPage.Skills, ExtensionPage.Hooks, ExtensionPage.Plugins).forEach { tab ->
                FilterChip(selected = page == tab, enabled = !busy, onClick = { page = tab }, label = { Text(tab.label) })
            }
        }
        if (mcp && thread == null) Text("请先在聊天中启动 Codex 线程，再测试工具。")
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        notice?.let { Text(it) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!busy && error == null && entries.isEmpty()) Text("暂无${page.label}记录")
        if (entries.isNotEmpty()) SettingsGroup {
            entries.take(limit).forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style = MaterialTheme.typography.titleSmall)
                        Text(item.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!item.server?.tools.isNullOrEmpty()) {
                        TextButton(enabled = !busy && thread != null, onClick = { testing = item }) { Text("测试工具") }
                    }
                    item.action?.let { action ->
                        TextButton(enabled = !busy, onClick = { pending = item }) { Text(action.label) }
                    }
                }
            }
        }
        if (limit < entries.size) TextButton(onClick = { limit += 10 }) { Text("显示更多（$limit / ${entries.size}）") }
        testing?.let { item ->
            NativeToolDialog(model.backend, requireNotNull(thread), item) { testing = null }
        }
        pending?.let { item ->
            val action = requireNotNull(item.action)
            AlertDialog(onDismissRequest = { pending = null }, title = { Text("${action.label} ${item.name}？") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(item.detail)
                        if (mcp) Text("将打开浏览器，请核对授权网站与权限。")
                        if (action.method == "plugin/install") Text("插件可能运行命令或连接外部服务，请确认来源可信。")
                    }
                }, confirmButton = {
                    TextButton(onClick = { pending = null; load(true, action, item) }) { Text(action.label) }
                }, dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } })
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
        title = { Text(when {
            running -> "正在调用"
            result != null -> "测试结果"
            args != null -> "确认调用工具？"
            tool != null -> "填写工具参数"
            else -> "选择工具"
        }) },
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
                            Text("线程 $thread")
                            Text("将发送以下参数，工具可能修改数据或访问外部服务。", color = MaterialTheme.colorScheme.error)
                            Text(args.toString())
                        }
                        else -> {
                            if (tool.description.isNotBlank()) Text(tool.description)
                            Text("输入结构\n${tool.schema}")
                            OutlinedTextField(value = input, onValueChange = { input = it }, label = { Text("参数（JSON 对象）") },
                                isError = parsed == null, minLines = 3, modifier = Modifier.fillMaxWidth())
                            if (parsed == null) Text("请输入有效的 JSON 对象。", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                running -> Unit
                result != null -> TextButton(onClick = close) { Text("关闭") }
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
                }) { Text("确认调用") }
                tool != null -> TextButton(enabled = parsed != null, onClick = { confirmedArgs = parsed }) { Text("核对参数") }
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
            }) { Text(if (tool == null) "取消" else "返回") }
        }
    )
}
