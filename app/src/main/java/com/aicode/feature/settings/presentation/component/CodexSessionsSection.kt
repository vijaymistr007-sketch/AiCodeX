package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.domain.codex.CodexBackend.CodexThread
import com.aicode.feature.settings.presentation.CodexSessionsViewModel
import com.aicode.feature.agent.domain.codex.codexDisplayText
import compose.icons.FeatherIcons
import compose.icons.feathericons.MessageSquare

@Composable
private fun CodexHistoryDialog(thread: CodexThread, model: CodexSessionsViewModel, resume: Boolean, busy: Boolean, onClose: () -> Unit) {
    val rows = remember { mutableStateListOf<Pair<String, String>>() }
    val seenCursors = remember { mutableSetOf<String>() }
    val seen = remember { mutableSetOf<String>() }
    var cursor by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    if (loading) LaunchedEffect(Unit) {
        try {
            val (page, next) = model.historyPage(thread.id, cursor)
            rows.addAll(page.toList().filter { seen.add(it.first) })
            cursor = next?.takeIf { it.isNotBlank() && seenCursors.add(it) }
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
        loading = false
    }
    AlertDialog(onDismissRequest = onClose, title = { Text(if (resume) "恢复前查看历史" else "会话历史 · 最新在前") }, text = {
        LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            item {
                Text(codexDisplayText(thread.title.ifBlank { thread.id }), maxLines = 2)
                if (resume) Text("恢复会将当前选中的本地聊天绑定到此会话。历史仅供查阅，不会导入聊天。最新回合在前。", style = MaterialTheme.typography.bodySmall)
            }
            items(rows, key = { it.first }) { row ->
                Text(row.second)
                HorizontalDivider()
            }
            item {
                when {
                    loading -> Text("正在读取历史…")
                    failed -> TextButton(onClick = { loading = true }) { Text("读取失败，点击重试") }
                    cursor != null -> TextButton(onClick = { loading = true }) { Text("加载更早回合") }
                    rows.isEmpty() -> Text("暂无历史消息")
                    else -> Text("已到最早回合")
                }
            }
        }
    }, confirmButton = {
        if (resume) TextButton(enabled = !busy && (!loading || rows.isNotEmpty()), onClick = {
            onClose()
            model.resume(thread.id)
        }) { Text(stringResource(R.string.codex_resume)) }
        else TextButton(onClick = onClose) { Text("关闭") }
    }, dismissButton = {
        if (resume) TextButton(onClick = onClose) { Text(stringResource(R.string.common_cancel)) }
    })
}

@Composable
fun CodexSessionsSection(viewModel: CodexSessionsViewModel = hiltViewModel()) {
    val threads by viewModel.threads.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val loadingMore by viewModel.loadingMore.collectAsStateWithLifecycle()
    val hasMore by viewModel.hasMore.collectAsStateWithLifecycle()
    val archived by viewModel.archived.collectAsStateWithLifecycle()
    val acting by viewModel.acting.collectAsStateWithLifecycle()
    val busy = loading || loadingMore || acting
    var history by remember(archived) { mutableStateOf<Pair<CodexThread, Boolean>?>(null) }
    var deleting by remember(archived) { mutableStateOf<CodexThread?>(null) }
    var editing by remember(archived) { mutableStateOf<CodexThread?>(null) }
    val inset = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
    Column(Modifier.fillMaxSize()) {
        SettingsGroupHeader(text = stringResource(R.string.settings_codex_sessions))
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            FilterChip(selected = !archived, onClick = { viewModel.selectArchive(false) }, enabled = !busy, label = { Text("当前会话") })
            FilterChip(selected = archived, onClick = { viewModel.selectArchive(true) }, enabled = !busy, label = { Text("已归档") })
            TextButton(onClick = viewModel::refresh, enabled = !busy) { Text(stringResource(R.string.common_refresh)) }
        }
        if (!archived) CodexTerminalEntry(viewModel, busy)
        message?.let { Text(it, inset, style = MaterialTheme.typography.bodySmall, maxLines = 3) }
        if (acting || loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        key(archived) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = Spacing.xl)) {
                if (threads.isNotEmpty()) SettingsGroup {
                    threads.forEachIndexed { index, thread ->
                        if (index > 0) SettingsDivider()
                        key(thread.id) {
                            var expanded by remember { mutableStateOf(false) }
                            SettingsRow(
                                icon = FeatherIcons.MessageSquare,
                                title = codexDisplayText(thread.title.ifBlank { thread.id }),
                                subtitle = thread.id,
                                trailing = {
                                    Box {
                                        TextButton(enabled = !busy, onClick = { expanded = true }) { Text(stringResource(R.string.common_more)) }
                                        DropdownMenu(expanded = expanded && !busy, onDismissRequest = { expanded = false }) {
                                            DropdownMenuItem(text = { Text("查看历史") }, onClick = { expanded = false; history = thread to false })
                                            if (archived) {
                                                DropdownMenuItem(text = { Text("取消归档") }, onClick = { expanded = false; viewModel.unarchive(thread.id) })
                                            } else {
                                                DropdownMenuItem(text = { Text(stringResource(R.string.codex_resume)) }, onClick = { expanded = false; history = thread to true })
                                                DropdownMenuItem(text = { Text(stringResource(R.string.codex_fork)) }, onClick = { expanded = false; viewModel.fork(thread.id) })
                                                DropdownMenuItem(text = { Text(stringResource(R.string.codex_archive)) }, onClick = { expanded = false; viewModel.archive(thread.id) })
                                            }
                                            DropdownMenuItem(text = { Text(stringResource(R.string.common_rename)) }, onClick = { expanded = false; editing = thread })
                                            DropdownMenuItem(text = { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) }, onClick = { expanded = false; deleting = thread })
                                        }
                                    }
                                }
                            )
                        }
                    }
                } else if (!busy && error == null && !hasMore) {
                    Text(if (archived) "暂无已归档会话" else stringResource(R.string.settings_codex_sessions_empty), inset)
                }
                error?.let { Text(it, inset, color = MaterialTheme.colorScheme.error) }
                if (hasMore || error != null) {
                    TextButton(onClick = { if (error != null) viewModel.retry() else viewModel.loadMore() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text(when {
                            loadingMore -> stringResource(R.string.common_loading)
                            error != null -> stringResource(R.string.common_retry)
                            else -> "加载更多"
                        })
                    }
                }
            }
        }
    }
    history?.let { (thread, resume) ->
        key(thread.id) { CodexHistoryDialog(thread, viewModel, resume, busy, onClose = { history = null }) }
    }
    editing?.let { thread ->
        var name by remember(thread.id) { mutableStateOf(thread.title) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(R.string.common_rename)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.common_cancel)) } },
            confirmButton = {
                TextButton(enabled = !busy && name.isNotBlank() && name.trim() != thread.title, onClick = {
                    editing = null
                    viewModel.rename(thread.id, name.trim())
                }) { Text(stringResource(R.string.common_save)) }
            }
        )
    }
    deleting?.let { thread ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除会话？") },
            text = { Text("${thread.title.take(60)}\n${thread.id}\n\n删除后无法撤销。") },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    deleting = null
                    viewModel.delete(thread.id)
                }) { Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}
