package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.core.theme.Spacing
import com.aicode.feature.settings.presentation.CodexSessionsViewModel
import com.aicode.feature.settings.presentation.SessionTerminal
import com.aicode.feature.settings.presentation.CommandTerminal
import com.aicode.feature.settings.presentation.TerminalPage

@Composable
internal fun CodexTerminalEntry(viewModel: CodexSessionsViewModel, busy: Boolean) {
    val target by viewModel.terminalTarget.collectAsStateWithLifecycle()
    val page by viewModel.terminals.collectAsStateWithLifecycle()
    var open by remember(target) { mutableStateOf(false) }
    Row(Modifier.padding(horizontal = Spacing.lg)) {
        LiveTerminalEntry()
        TextButton(
            enabled = !busy && !page.loading,
            onClick = { open = true; viewModel.refreshTerminals() }
        ) { Text("后台终端") }
    }
    if (!open) return
    TerminalDialog(page.takeIf { it.target == target } ?: TerminalPage(target), busy, { open = false }, { viewModel.refreshTerminals(it) })
}

@Composable
internal fun TerminalDialog(
    page: TerminalPage,
    busy: Boolean,
    close: () -> Unit,
    refresh: (SessionTerminal?) -> Unit,
    link: CommandTerminal? = null,
    output: String? = null
) {
    val target = page.target
    var pending by remember(page, link) { mutableStateOf<SessionTerminal?>(null) }
    val stop = pending
    if (stop != null) {
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("终止后台终端？") },
            text = { Text("${stop.command.take(160)}\nID ${stop.processId}\n\n终止会中断正在执行的任务。") },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    pending = null
                    refresh(stop)
                }) { Text("终止", color = MaterialTheme.colorScheme.error) }
            }
        )
        return
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("后台终端") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                if (link != null) {
                    Text(link.command, fontFamily = FontFamily.Monospace, maxLines = 4)
                    Text("当前命令 · ID ${link.processId}")
                    if (!output.isNullOrBlank()) Text(output.takeLast(1500), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    if (!page.loading && page.notice == null && page.rows.none { it.processId == link.processId }) {
                        Text("该进程未在后台列表中，可能仍在前台执行或已结束。")
                    }
                } else Text("会话后台任务仅支持查看和终止。", style = MaterialTheme.typography.bodySmall)
                val thread = target?.threadId
                if (thread == null) {
                    Text("暂无已连接的 Codex 会话，请先在聊天中启动会话。")
                } else {
                    Text("活动会话 · $thread", style = MaterialTheme.typography.bodySmall)
                    if (page.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    page.notice?.let { Text(it) }
                    if (!page.loading && page.rows.isEmpty() && page.notice == null && !page.more) Text("暂无后台终端")
                    page.rows.sortedByDescending { it.processId == link?.processId }.forEach { row ->
                        SettingsDivider()
                        Text(if (row.processId == link?.processId) "当前命令 · 后台运行中" else "后台运行中")
                        Text(row.command, fontFamily = FontFamily.Monospace, maxLines = 4)
                        Text(row.cwd, style = MaterialTheme.typography.bodySmall)
                        Text(listOfNotNull(
                            "ID ${row.processId}", row.pid?.let { "PID $it" },
                            row.cpu?.let { "CPU $it%" }, row.rssKb?.let { "$it KB" }
                        ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        if (link == null || link.matches(page, row)) TextButton(modifier = Modifier.align(Alignment.End), enabled = !busy && !page.loading, onClick = { pending = row }) {
                            Text("终止", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (page.more) Text("还有更多终端，当前仅显示首页")
                }
            }
        },
        dismissButton = {
            if (target != null) TextButton(enabled = !busy && !page.loading, onClick = { refresh(null) }) { Text("刷新") }
        },
        confirmButton = { TextButton(onClick = close) { Text("关闭") } }
    )
}
