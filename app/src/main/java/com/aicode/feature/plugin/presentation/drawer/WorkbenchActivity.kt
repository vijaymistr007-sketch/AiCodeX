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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.model.TEAM_WORKFLOW
import com.aicode.feature.agent.presentation.component.TeamRoster
import com.aicode.feature.agent.presentation.AIAgentViewModel
import com.aicode.feature.agent.presentation.AgentUIState
import com.aicode.feature.agent.presentation.component.AgentOutput
import com.aicode.feature.agent.presentation.component.CodexAgentRow

@Composable
internal fun WorkbenchActivity(workspacePath: String, onOpenMember: (String, String) -> Unit) {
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
    var showUsageDetails by remember(session?.id) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ActivitySessions(stringResource(R.string.workbench_running_tasks), active, workspacePath) {
            stringResource(if (it.parentId != null) R.string.workbench_child_agent else R.string.workbench_running)
        }
        key(workspacePath, session?.id) {
            val native = if (session == null) emptyList() else {
                val rows by remember(vm, session.id) { vm.codexAgents(session.id) }
                    .collectAsStateWithLifecycle(initialValue = emptyList())
                rows
            }
            if (session != null && session.workflowId == TEAM_WORKFLOW) {
                TeamRoster(native, running(session)) { id -> onOpenMember(session.id, id) }
            } else ActivitySessions(stringResource(R.string.workbench_child_sessions), agents, workspacePath, native) {
                when {
                    running(it) -> stringResource(R.string.workbench_running)
                    states[it.id] is AgentUIState.Error -> stringResource(R.string.workbench_failed)
                    else -> stringResource(R.string.workbench_idle)
                }
            }
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.workbench_current_context), style = MaterialTheme.typography.titleSmall)
                val detail = when {
                    usage != null -> stringResource(
                        if (usage.estimated) R.string.workbench_usage_context_estimated
                        else R.string.workbench_usage_context_value,
                        if (budget != null) "${usage.inputTokens} / $budget" else usage.inputTokens.toString()
                    )
                    session == null -> stringResource(R.string.workbench_no_session)
                    session.lastInputTokens > 0 -> stringResource(R.string.workbench_usage_last_input, session.lastInputTokens)
                    else -> stringResource(R.string.workbench_usage_empty)
                }
                Text(detail, style = MaterialTheme.typography.bodySmall)
                if (usage != null && budget != null) {
                    LinearProgressIndicator(
                        progress = { (usage.inputTokens.toFloat() / budget).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                TextButton(onClick = { showUsageDetails = !showUsageDetails }) {
                    Text(stringResource(if (showUsageDetails) R.string.workbench_usage_collapse else R.string.workbench_usage_show))
                }
                if (showUsageDetails) {
                    Text(stringResource(R.string.workbench_usage_context_details), style = MaterialTheme.typography.labelMedium)
                    if (usage != null) {
                        val contextValue = if (budget != null) "${usage.inputTokens} / $budget" else usage.inputTokens.toString()
                        Text(
                            stringResource(
                                if (usage.estimated) R.string.workbench_usage_context_estimated
                                else R.string.workbench_usage_context_value,
                                contextValue
                            ),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (session != null) {
                        Text(stringResource(R.string.workbench_usage_input_total, session.totalInputTokens),
                            style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.workbench_usage_output_total, session.totalOutputTokens),
                            style = MaterialTheme.typography.bodySmall)
                        if (session.lastInputTokens > 0) {
                            Text(stringResource(R.string.workbench_usage_last_input, session.lastInputTokens),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivitySessions(
    title: String,
    sessions: List<ChatSession>,
    workspacePath: String,
    native: List<Pair<String, AgentOutput>> = emptyList(),
    status: @Composable (ChatSession) -> String
) {
    var expanded by remember(workspacePath) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val count = sessions.size + native.size
            Text("$title · $count", style = MaterialTheme.typography.titleSmall)
            if (count == 0) {
                Text(stringResource(R.string.workbench_empty_sessions, title), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            (if (expanded) native else native.take(3)).forEach { (id, agent) ->
                key(id) { CodexAgentRow(id, agent) }
            }
            (if (expanded) sessions else sessions.take((3 - native.size).coerceAtLeast(0))).forEach { session ->
                Text(
                    stringResource(R.string.workbench_session_title, status(session),
                        session.title.ifBlank { stringResource(R.string.workbench_untitled_session) }),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (count > 3) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.workbench_collapse else R.string.workbench_expand_all))
                }
            }
        }
    }
}
