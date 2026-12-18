package com.aicode.feature.plugin.presentation.drawer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.presentation.AIAgentViewModel
import com.aicode.feature.agent.presentation.AgentUIState

@Composable
internal fun WorkbenchActivity(workspacePath: String, onUsage: () -> Unit) {
    val vm: AIAgentViewModel = hiltViewModel()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val children by vm.subSessionsByParent.collectAsStateWithLifecycle()
    val states by vm.agentStates.collectAsStateWithLifecycle()
    val current by vm.currentSessionState.collectAsStateWithLifecycle()
    val usages by vm.contextUsages.collectAsStateWithLifecycle()
    val roots = sessions.filter { it.workspacePath == workspacePath }
    fun running(session: ChatSession) = when (states[session.id]) {
        AgentUIState.Loading, AgentUIState.Streaming -> true
        else -> false
    }
    val agents = roots.flatMap { children[it.id].orEmpty() }
        .sortedWith(compareByDescending<ChatSession> { running(it) }.thenByDescending { it.updatedAt })
    val active = (roots + agents).filter(::running)
    val session = current?.takeIf { it.workspacePath == workspacePath }
    val usage = session?.let { usages[it.id] }
    val budget = usage?.inputBudget?.takeIf { it > 0 }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ActivitySessions("运行任务", active, workspacePath) { if (it.parentId != null) "子代理" else "运行中" }
        ActivitySessions("子代理会话", agents, workspacePath) {
            when {
                running(it) -> "运行中"
                states[it.id] is AgentUIState.Error -> "出错"
                else -> "未运行"
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("当前会话上下文", style = MaterialTheme.typography.titleSmall)
                val detail = when {
                    usage != null -> buildString {
                        if (usage.estimated) append("约 ")
                        append(usage.inputTokens)
                        if (budget != null) append(" / $budget")
                        append(" tokens")
                    }
                    session == null -> "未选择会话"
                    session.lastInputTokens > 0 -> "上次输入 ${session.lastInputTokens} tokens"
                    else -> "暂无用量数据"
                }
                Text(detail, style = MaterialTheme.typography.bodySmall)
                if (usage != null && budget != null) {
                    LinearProgressIndicator(
                        progress = { (usage.inputTokens.toFloat() / budget).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                TextButton(onClick = onUsage) { Text("查看用量") }
            }
        }
    }
}

@Composable
private fun ActivitySessions(
    title: String,
    sessions: List<ChatSession>,
    workspacePath: String,
    status: (ChatSession) -> String
) {
    var expanded by remember(workspacePath) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$title · ${sessions.size}", style = MaterialTheme.typography.titleSmall)
            if (sessions.isEmpty()) {
                Text("暂无$title", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            (if (expanded) sessions else sessions.take(3)).forEach { session ->
                Text(
                    "${status(session)} · ${session.title.ifBlank { "未命名会话" }}",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (sessions.size > 3) {
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "展开全部") }
            }
        }
    }
}
