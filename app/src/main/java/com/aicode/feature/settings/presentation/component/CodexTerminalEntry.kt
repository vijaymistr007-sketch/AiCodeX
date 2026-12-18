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
    var pending by remember(page) { mutableStateOf<SessionTerminal?>(null) }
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
                    viewModel.refreshTerminals(stop)
                }) { Text("终止", color = MaterialTheme.colorScheme.error) }
            }
        )
        return
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("后台终端") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text("会话后台任务仅支持查看和终止，无法接管输入或读取实时输出。", style = MaterialTheme.typography.bodySmall)
                val thread = target?.threadId
                if (thread == null) {
                    Text("暂无已连接的 Codex 会话，请先在聊天中启动会话。")
                } else if (page.target == target) {
                    Text("活动会话 · $thread", style = MaterialTheme.typography.bodySmall)
                    if (page.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    page.notice?.let { Text(it) }
                    if (!page.loading && page.rows.isEmpty() && page.notice == null && !page.more) Text("暂无后台终端")
                    page.rows.forEach { row ->
                        SettingsDivider()
                        Text(row.command, fontFamily = FontFamily.Monospace, maxLines = 4)
                        Text(row.cwd, style = MaterialTheme.typography.bodySmall)
                        Text(listOfNotNull(
                            "ID ${row.processId}", row.pid?.let { "PID $it" },
                            row.cpu?.let { "CPU $it%" }, row.rssKb?.let { "$it KB" }
                        ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        TextButton(modifier = Modifier.align(Alignment.End), enabled = !busy, onClick = { pending = row }) {
                            Text("终止", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (page.more) Text("还有更多终端，当前仅显示首页")
                }
            }
        },
        dismissButton = {
            if (target != null) TextButton(enabled = !busy && !page.loading, onClick = { viewModel.refreshTerminals() }) { Text("刷新") }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } }
    )
}
