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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.feature.agent.domain.codex.childErrorText
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
internal data class AgentSnapshot(val tool: String, val status: String, val agents: Map<String, AgentOutput>)

@Serializable
internal data class AgentOutput(val status: String, val message: String, val name: String = "")

internal fun parseAgentSnapshot(raw: String): AgentSnapshot? = try {
    val snapshot = Json.decodeFromString<AgentSnapshot>(raw)
    if (!snapshot.status.startsWith("failed · ")) snapshot else snapshot.copy(
        status = "failed",
        agents = snapshot.agents.mapValues { (_, output) ->
            output.copy(status = "failed", message = childErrorText(snapshot.status.substringAfter(" · ")))
        }
    )
} catch (_: IllegalArgumentException) {
    null
}

internal fun mergeAgentSnapshots(rows: List<String>): List<Pair<String, AgentOutput>> {
    val agents = linkedMapOf<String, AgentOutput>()
    for (row in rows) {
        val snapshot = parseAgentSnapshot(row) ?: continue
        for ((id, output) in snapshot.agents) {
            if (id.isBlank()) continue
            val previous = agents.remove(id)
            agents[id] = AgentOutput(
                status = output.status.ifBlank { previous?.status.orEmpty() },
                message = output.message.ifBlank { previous?.message.orEmpty() },
                name = output.name.ifBlank { previous?.name.orEmpty() }
            )
        }
    }
    return agents.toList().asReversed()
}

@Composable
private fun statusLabel(value: String) = stringResource(when (value.lowercase()) {
    "pendinginit", "pending_init" -> R.string.subagent_card_status_dispatched
    "running", "inprogress" -> R.string.subagent_card_status_running
    "completed" -> R.string.subagent_card_status_completed
    "failed", "errored", "notfound" -> R.string.subagent_card_status_failed
    "interrupted", "shutdown" -> R.string.subagent_card_status_stopped
    else -> R.string.subagent_card_status_unknown
})

@Composable
internal fun CodexAgentRow(id: String, agent: AgentOutput) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    val failed = agent.status in setOf("failed", "errored", "notFound")
    Column(Modifier.fillMaxWidth().background(colors.surface.copy(alpha = .65f), MaterialTheme.shapes.medium)) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }
                .heightIn(min = 48.dp).padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(agent.name.ifBlank { id }, Modifier.weight(1f), style = type.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(statusLabel(agent.status), color = if (failed) colors.error else colors.onSurfaceVariant, style = type.labelMedium)
            Text(stringResource(if (expanded) R.string.common_collapse_action else R.string.common_expand),
                color = colors.primary, style = type.labelMedium)
        }
        if (expanded) {
            SelectionContainer {
                Text(agent.message.ifBlank { stringResource(R.string.plugin_tool_run_no_output) },
                    Modifier.padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.md), style = type.bodyMedium)
            }
            ChildThreadControls(id)
        }
    }
}

@Composable
internal fun CodexAgentsCard(snapshot: AgentSnapshot) {
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(stringResource(R.string.subagent_dispatch_title), style = MaterialTheme.typography.titleSmall)
        if (snapshot.agents.values.none { it.name.isNotBlank() }) {
            Text("${snapshot.tool} · ${statusLabel(snapshot.status)}", color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        snapshot.agents.forEach { (id, agent) -> key(id) { CodexAgentRow(id, agent) } }
    }
}
