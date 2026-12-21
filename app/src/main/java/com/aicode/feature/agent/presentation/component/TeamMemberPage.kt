package com.aicode.feature.agent.presentation.component

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppTextField
import com.aicode.feature.agent.domain.codex.CodexTeamLog
import com.aicode.feature.agent.domain.codex.codexConversationText
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowDown
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.ArrowUp
import compose.icons.feathericons.RefreshCw
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun TeamMemberPage(
    id: String,
    agent: AgentOutput,
    entries: List<CodexTeamLog>,
    direct: Boolean,
    canStop: Boolean,
    busy: Boolean,
    needsReview: Boolean,
    historical: Boolean,
    notice: String,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    draft: String,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val name = agent.name.ifBlank { id }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var confirming by remember(id, canStop, agent.startedAt, agent.turnId) { mutableStateOf(false) }
    BackHandler { if (confirming) confirming = false else onBack() }

    Box(modifier.fillMaxSize()) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.xs, vertical = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    IconButton(onClick = onBack) {
                        Icon(FeatherIcons.ArrowLeft, stringResource(R.string.team_member_back))
                    }
                    TeamAvatar(name)
                    Column(Modifier.weight(1f)) {
                        Text(name, style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val status = statusLabel(agent.status)
                        Text(
                            if (agent.activity.isBlank()) status else "$status · ${agent.activity}",
                            color = colors.onSurfaceVariant, style = type.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!historical) IconButton(onClick = onRefresh, enabled = !busy) {
                        if (busy) CircularProgressIndicator(Modifier.size(Spacing.xl))
                        else Icon(FeatherIcons.RefreshCw, stringResource(R.string.common_refresh))
                    }
                }
                TeamMemberStats(agent)
                HorizontalDivider(color = MaterialTheme.semanticColors.subtleBorder)
                key(id) {
                    TeamMemberTimeline(id, agent, entries, Modifier.weight(1f).fillMaxWidth())
                }
                HorizontalDivider(color = MaterialTheme.semanticColors.subtleBorder)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    if (notice.isNotBlank()) {
                        Text(notice, style = type.bodySmall, color = if (needsReview) colors.error else colors.onSurfaceVariant)
                    }
                    if (historical) {
                        Text(stringResource(R.string.team_past_turn), style = type.bodySmall, color = colors.onSurfaceVariant)
                    } else if (confirming) {
                        Text(stringResource(R.string.team_member_stop_prompt, name), style = type.bodyMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.common_cancel)) }
                            TextButton(
                                enabled = canStop && !busy && !needsReview,
                                onClick = {
                                    confirming = false
                                    onStop()
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = colors.error)
                            ) { Text(stringResource(R.string.team_member_stop_confirm)) }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppTextField(
                                value = draft,
                                onValueChange = onDraft,
                                modifier = Modifier.weight(1f),
                                label = stringResource(if (direct) R.string.team_member_instruction else R.string.team_member_relay),
                                singleLine = false,
                                maxLines = 4,
                                trailingIcon = {
                                    FilledIconButton(
                                        enabled = !busy && !needsReview && draft.isNotBlank(),
                                        onClick = onSend
                                    ) {
                                        Icon(FeatherIcons.ArrowUp, stringResource(if (direct) R.string.chat_send else R.string.team_member_relay))
                                    }
                                }
                            )
                            if (canStop) {
                                TextButton(
                                    enabled = !busy && !needsReview,
                                    onClick = { confirming = true },
                                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error)
                                ) { Text(stringResource(R.string.subagent_card_stop)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TeamMemberStats(agent: AgentOutput) {
    val running = agent.startedAt > 0 && agent.endedAt <= 0 &&
        agent.status.lowercase() in setOf("running", "inprogress", "active")
    val end = if (running) {
        val now by produceState(System.currentTimeMillis(), agent.startedAt) {
            while (true) {
                delay(1000)
                value = System.currentTimeMillis()
            }
        }
        now
    } else agent.endedAt
    val stats = buildList {
        if (agent.model.isNotBlank()) add(agent.model)
        if (agent.startedAt > 0 && end > agent.startedAt) {
            add(stringResource(R.string.team_member_duration, formatTaskDuration(end - agent.startedAt)))
        }
        if (agent.tokens > 0) add(stringResource(R.string.team_member_tokens, agent.tokens))
        if (agent.files.isNotEmpty()) add(stringResource(R.string.team_member_files, agent.files.size))
    }
    if (stats.isNotEmpty()) {
        Text(
            stats.joinToString(" · "),
            Modifier.padding(start = Spacing.lg, end = Spacing.lg, bottom = Spacing.sm),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TeamMemberTimeline(id: String, agent: AgentOutput, entries: List<CodexTeamLog>, modifier: Modifier) {
    val logs = remember(id, entries, agent.message, agent.status, agent.endedAt, agent.turnId) {
        val memberLogs = entries.filterTo(mutableListOf()) { it.threadId == id && it.kind != "tool" }
        // 快照可能合并了多条回复和错误，仅在缺少逐条输出时使用。
        if (agent.message.isNotBlank() && memberLogs.none {
                (it.kind == "message" || it.kind == "error") && (agent.turnId.isBlank() || it.turnId == agent.turnId)
            }) {
            val kind = if (agent.status.lowercase() in setOf("failed", "errored", "notfound")) "error" else "message"
            memberLogs.add(CodexTeamLog(id, kind, "", agent.message, agent.endedAt))
        }
        memberLogs.sortBy { if (it.time > 0) it.time else Long.MAX_VALUE }
        memberLogs.asReversed().mapNotNull { entry ->
            val text = if (entry.kind == "user") entry.text else codexConversationText(entry.text)
            if (text.isBlank()) null else entry.copy(text = text)
        }
    }
    val timeFormat = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()) }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showBottom by remember { derivedStateOf { state.canScrollBackward } }
    Box(modifier) {
        if (logs.isEmpty()) {
            Text(stringResource(R.string.team_member_empty), Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = state,
                reverseLayout = true,
                contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.Top)
            ) {
                // 固定底部锚点，追加时跟随最新记录；上滑后按正序索引保留阅读位置。
                item(key = "bottom") { Spacer(Modifier.height(Spacing.xs)) }
                itemsIndexed(logs, key = { index, _ -> logs.lastIndex - index }) { _, entry ->
                    TeamMemberEntry(entry, timeFormat)
                }
            }
            if (showBottom) {
                FilledTonalIconButton(
                    onClick = { scope.launch { state.scrollToItem(0) } },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.md)
                ) { Icon(FeatherIcons.ArrowDown, stringResource(R.string.common_scroll_to_bottom)) }
            }
        }
    }
}

@Composable
private fun TeamMemberEntry(entry: CodexTeamLog, timeFormat: DateTimeFormatter) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val label = stringResource(when (entry.kind) {
        "task" -> R.string.team_member_task
        "summary" -> R.string.team_member_summary
        "question" -> R.string.team_member_question
        "answer" -> R.string.team_member_answer
        "error" -> R.string.team_member_error
        "user" -> R.string.team_member_user
        else -> R.string.team_member_message
    })
    val background = when (entry.kind) {
        "user", "answer" -> colors.primaryContainer
        "question" -> colors.secondaryContainer
        "error" -> colors.errorContainer
        else -> MaterialTheme.semanticColors.cardSurface
    }
    val foreground = when (entry.kind) {
        "user", "answer" -> colors.onPrimaryContainer
        "question" -> colors.onSecondaryContainer
        "error" -> colors.onErrorContainer
        else -> colors.onSurface
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(Radius.mdLarge), color = background, contentColor = foreground) {
        SelectionContainer {
            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = type.labelLarge)
                    if (entry.time > 0) {
                        Text(timeFormat.format(Instant.ofEpochMilli(entry.time)), style = type.labelSmall)
                    }
                }
                if (entry.title.isNotBlank() && entry.title != label && entry.title != entry.text) {
                    Text(entry.title, style = type.titleSmall)
                }
                if (entry.text.isNotBlank()) {
                    if (entry.kind == "summary") {
                        ReasoningBubble(text = entry.text, sessionKey = "${entry.threadId}:${entry.turnId}:${entry.time}")
                    } else if (entry.kind == "error") {
                        Text(entry.text, style = type.bodySmall, fontFamily = FontFamily.Monospace)
                    } else {
                        MarkdownContent(text = entry.text, color = foreground)
                    }
                }
            }
        }
    }
}
