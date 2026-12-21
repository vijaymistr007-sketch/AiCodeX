package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.feature.agent.domain.codex.CodexTeamLog
import com.aicode.feature.agent.domain.codex.codexConversationText
import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.model.TEAM_WORKFLOW
import com.aicode.feature.agent.presentation.AIAgentViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Users
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

internal enum class TeamDisplay(val label: Int) {
    Brief(R.string.team_mode_brief), Group(R.string.team_mode_group), Detail(R.string.team_mode_detail)
}

internal typealias TeamMembers = List<Pair<String, AgentOutput>>

internal fun AgentOutput.active() = status.lowercase() in setOf("running", "inprogress", "pendinginit", "pending_init")

internal fun TeamMembers.mentionName(id: String, agent: AgentOutput): String =
    agent.name.takeIf { name -> name.isNotBlank() && name.none(Char::isWhitespace) &&
        name.lowercase() !in setOf("lead", "all", "主代理", "所有人") && count { it.second.name == name } == 1 } ?: id

internal fun teamMentionTarget(text: String, members: TeamMembers): String? {
    if (!text.startsWith('@')) return null
    val name = text.drop(1).takeWhile { !it.isWhitespace() }
    return when (name.lowercase()) {
        "所有人", "all" -> "all"
        "主代理", "lead" -> "lead"
        else -> {
            val matches = members.filter { (id, agent) -> id == name || agent.name == name }
            when {
                matches.size == 1 -> matches.single().first
                matches.size > 1 || name.isBlank() -> ""
                else -> null
            }
        }
    }
}

@Composable
internal fun ChatChannelShortcuts(selected: ChatSession?, enabled: Boolean, onSelect: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        for (group in listOf(false, true)) {
            val current = selected != null && (selected.workflowId == TEAM_WORKFLOW) == group
            Surface(onClick = { onSelect(group) }, enabled = enabled, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(Radius.mdLarge),
                color = if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.semanticColors.cardSurface,
                contentColor = if (current) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface) {
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterHorizontally)) {
                    Icon(if (group) FeatherIcons.Users else FeatherIcons.MessageSquare, null, Modifier.size(18.dp))
                    Text(stringResource(if (group) R.string.team_group else R.string.team_chat), style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

@Composable
internal fun TeamAvatar(name: String) {
    val colors = MaterialTheme.colorScheme
    val pair = when (name.hashCode().mod(3)) {
        0 -> colors.primaryContainer to colors.onPrimaryContainer
        1 -> colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.tertiaryContainer to colors.onTertiaryContainer
    }
    Box(Modifier.size(Spacing.xxl).background(pair.first, CircleShape), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleSmall, color = pair.second)
    }
}

@Composable
internal fun TeamLeadLabel() {
    Row(Modifier.padding(vertical = Spacing.sm), horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically) {
        val lead = stringResource(R.string.team_lead)
        TeamAvatar(lead)
        Text(lead, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun TeamWelcome(modifier: Modifier = Modifier) {
    Column(modifier.padding(Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md, Alignment.CenterVertically)) {
        Icon(FeatherIcons.Users, null, Modifier.size(Spacing.xxl), tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.team_welcome), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.team_intro), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun TeamBar(members: TeamMembers, display: TeamDisplay, onMode: (TeamDisplay) -> Unit, onOpen: (String) -> Unit) {
    var modeMenu by remember { mutableStateOf(false) }
    var roster by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable { roster = !roster }.heightIn(min = 44.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            Icon(FeatherIcons.Users, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(if (members.isEmpty()) stringResource(R.string.team_empty)
                else stringResource(R.string.team_summary, members.size + 1, members.count { it.second.active() }),
                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            TextButton(onClick = { modeMenu = true }) { Text(stringResource(display.label)) }
            DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                TeamDisplay.entries.forEach { mode ->
                    DropdownMenuItem(text = { Text(stringResource(mode.label)) }, onClick = { modeMenu = false; onMode(mode) })
                }
            }
        }
    }
    if (roster && members.isNotEmpty()) {
        LazyColumn(Modifier.heightIn(max = 236.dp).padding(horizontal = Spacing.lg)) {
            items(members, key = { it.first }) { (id, agent) ->
                TeamRow(id, agent) { roster = false; onOpen(id) }
            }
        }
    }
}

@Composable
private fun TeamRow(id: String, agent: AgentOutput, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = agent.name.ifBlank { id }
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        TeamAvatar(name)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            val info = listOf(agent.model, agent.activity).filter { it.isNotBlank() }.joinToString(" · ")
            if (info.isNotBlank()) Text(info, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Text(statusLabel(agent.status), color = when {
            agent.active() -> colors.primary
            agent.status == "failed" -> colors.error
            else -> colors.onSurfaceVariant
        }, style = MaterialTheme.typography.labelMedium)
        Icon(FeatherIcons.ChevronRight, stringResource(R.string.team_view), Modifier.size(16.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
internal fun TeamRoster(members: TeamMembers, running: Boolean, onOpen: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val sorted = remember(members) { members.sortedByDescending { it.second.active() } }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(Radius.xl), color = MaterialTheme.semanticColors.cardSurface) {
        Column(Modifier.padding(Spacing.md)) {
            Text(stringResource(R.string.team_roster, members.size + 1), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.team_counts, members.count { it.second.active() },
                members.count { it.second.status == "completed" }, members.count { it.second.status == "failed" }),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                TeamLeadLabel()
                Text(stringResource(if (running) R.string.workbench_running else R.string.workbench_idle), style = MaterialTheme.typography.labelMedium)
            }
            (if (expanded) sorted else sorted.take(4)).forEach { (id, agent) ->
                key(id) { HorizontalDivider(); TeamRow(id, agent) { onOpen(id) } }
            }
            if (members.size > 4) TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.workbench_collapse else R.string.workbench_expand_all))
            }
        }
    }
}

@Composable
internal fun TeamMentions(value: String, members: TeamMembers, onSelect: (String) -> Unit) {
    if (!value.startsWith('@') || value.any(Char::isWhitespace)) return
    val names = listOf(stringResource(R.string.team_lead), stringResource(R.string.team_everyone)) +
        members.map { (id, agent) -> members.mentionName(id, agent) }
    val choices = names.filter { it.startsWith(value.drop(1), ignoreCase = true) }
    if (choices.isEmpty()) return
    Surface(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg), shape = RoundedCornerShape(Radius.xl),
        color = MaterialTheme.semanticColors.cardSurface, tonalElevation = Spacing.xs) {
        LazyColumn(Modifier.heightIn(max = 200.dp)) {
            item { Text(stringResource(R.string.team_mention), Modifier.padding(Spacing.md),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium) }
            items(choices) { name ->
                Row(Modifier.fillMaxWidth().clickable { onSelect("@$name ") }.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                    TeamAvatar(name)
                    Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

internal fun reportTools(entries: List<CodexTeamLog>, reportId: String, turnId: String) =
    entries.asReversed().asSequence().filter {
        it.kind == "tool" && it.reportId == reportId && (turnId.isBlank() || it.turnId == turnId)
    }.take(3).toList().asReversed()

@Composable
internal fun TeamExchange(raw: String, members: TeamMembers, cache: MarkdownRenderCache) {
    val entry = remember(raw) { runCatching { Json.decodeFromString<CodexTeamLog>(raw) }.getOrNull() } ?: return
    val member = members.firstOrNull { it.first == entry.threadId }?.second
    val name = member?.name?.ifBlank { entry.threadId } ?: entry.threadId
    val label = stringResource(if (entry.kind == "question") R.string.team_member_question else R.string.team_member_answer)
    val foreground = if (entry.kind == "question") MaterialTheme.colorScheme.onSecondaryContainer
        else MaterialTheme.colorScheme.onPrimaryContainer
    Surface(
        Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
        shape = RoundedCornerShape(Radius.mdLarge),
        color = if (entry.kind == "question") MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.primaryContainer,
        contentColor = foreground
    ) {
        Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text("$name · $label", style = MaterialTheme.typography.labelLarge)
            MarkdownContent(entry.text, foreground, cache = cache, compact = true)
        }
    }
}

@Composable
internal fun TeamReport(sessionId: String, reportId: String, raw: String, display: TeamDisplay, vm: AIAgentViewModel, cache: MarkdownRenderCache) {
    val snapshot = remember(raw) { parseAgentSnapshot(raw) } ?: return
    val colors = MaterialTheme.colorScheme
    for ((id, agent) in snapshot.agents) key(id) {
        val name = agent.name.ifBlank { id }
        val brief = display == TeamDisplay.Brief
        val showSummary = com.aicode.feature.settings.presentation.component.LocalShowReasoning.current && !brief
        val entries = if (showSummary || display == TeamDisplay.Detail) {
            val logs by remember(vm, sessionId, id) { vm.teamLog(sessionId, id) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            logs
        } else emptyList()
        val summary = if (showSummary) entries.lastOrNull {
            it.kind == "summary" && it.reportId == reportId && it.turnId == agent.turnId
        } else null
        val body = codexConversationText(if (agent.active()) agent.activity else agent.message)
        val mode = if (agent.status == "failed") TeamDisplay.Group else display
        val info = listOfNotNull(agent.model.takeIf(String::isNotBlank),
            if (agent.endedAt > agent.startedAt && agent.startedAt > 0) stringResource(R.string.team_elapsed, (agent.endedAt-agent.startedAt)/1000) else null,
            if (agent.files.isNotEmpty()) stringResource(R.string.team_files, agent.files.size) else null).joinToString(" · ")
        Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs)
            .background(MaterialTheme.semanticColors.cardSurface, RoundedCornerShape(Radius.xl))
            .clickable { vm.openTeamMember(sessionId, id, reportId) }.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                TeamAvatar(name)
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statusLabel(agent.status), style = MaterialTheme.typography.labelMedium,
                    color = if (agent.status == "failed") colors.error else colors.onSurfaceVariant)
            }
            if (summary != null) {
                val live = agent.active() && entries.lastOrNull() == summary
                ReasoningBubble(text = codexConversationText(summary.text), sessionKey = "$sessionId:$id:$reportId",
                    live = live, showTimer = live, timerStartMs = summary.time)
            }
            if (body.isNotBlank() && (!brief || !agent.active())) {
                if (mode == TeamDisplay.Brief) Text(body, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                else MarkdownContent(body.take(600) + if (body.length > 600) "…" else "", colors.onSurface, cache = cache, compact = true)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(info, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.team_view), color = colors.primary, style = MaterialTheme.typography.labelLarge)
            }
            if (display == TeamDisplay.Detail) {
                for (entry in reportTools(entries, reportId, agent.turnId)) {
                    HorizontalDivider()
                    Text(listOf(entry.title, entry.text.substringBefore('\n')).filter { it.isNotBlank() }.joinToString(" · "),
                        maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
