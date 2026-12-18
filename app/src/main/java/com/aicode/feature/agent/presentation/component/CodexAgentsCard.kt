package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
internal data class AgentSnapshot(val tool: String, val status: String, val agents: Map<String, AgentOutput>)

@Serializable
internal data class AgentOutput(val status: String, val message: String)

internal fun parseAgentSnapshot(raw: String): AgentSnapshot? = try {
    Json.decodeFromString<AgentSnapshot>(raw)
} catch (_: IllegalArgumentException) {
    null
}

private fun statusLabel(value: String) = when (value.lowercase()) {
    "pendinginit", "pending_init" -> "等待初始化"
    "running", "inprogress" -> "进行中"
    "completed" -> "已完成"
    "failed", "errored" -> "失败"
    "shutdown" -> "已关闭"
    "notfound" -> "未找到"
    else -> value.ifBlank { "未上报" }
}

@Composable
internal fun CodexAgentsCard(snapshot: AgentSnapshot) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("多智能体 · ${snapshot.agents.size}", style = type.titleSmall)
        Text("${snapshot.tool} · ${statusLabel(snapshot.status)}", color = colors.onSurfaceVariant, style = type.bodySmall)
        snapshot.agents.forEach { (id, agent) ->
            key(id) {
                var expanded by rememberSaveable { mutableStateOf(false) }
                val available = agent.message.isNotBlank()
                val label = statusLabel(agent.status)
                Column(Modifier.fillMaxWidth().background(colors.surfaceVariant.copy(alpha = .45f), MaterialTheme.shapes.medium)) {
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = available) { expanded = !expanded }
                            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(id, Modifier.weight(1f), style = type.bodySmall)
                        Text(label, color = if (label == "失败") colors.error else colors.onSurfaceVariant, style = type.labelMedium)
                        Text(
                            when {
                                !available -> "暂无输出"
                                expanded -> "收起输出"
                                else -> "展开输出"
                            },
                            color = if (available) colors.primary else colors.onSurfaceVariant,
                            style = type.labelMedium
                        )
                    }
                    ChildThreadControls(id)
                    if (available && expanded) {
                        SelectionContainer {
                            Text(agent.message, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), style = type.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
