package com.aicode.feature.agent.presentation.component

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.feature.agent.domain.codex.CodexTeamLog
import com.aicode.feature.agent.domain.codex.CodexTeamThread
import com.aicode.feature.agent.presentation.AIAgentViewModel
import kotlinx.coroutines.CancellationException
import com.aicode.feature.agent.presentation.run.MemberActionState
import com.aicode.feature.agent.presentation.run.MemberDelivery

internal fun memberTimeline(
    id: String, saved: List<CodexTeamLog>, live: CodexTeamThread?, summaries: Boolean,
    reportId: String? = null, turnId: String = ""
): List<CodexTeamLog> {
    val logs = saved.filter { entry ->
        entry.threadId == id && (summaries || entry.kind != "summary") &&
            (reportId == null || entry.reportId == reportId ||
                (entry.reportId.isEmpty() && turnId.isNotBlank() && entry.turnId == turnId))
    }
    if (live == null || live.threadId != id) return logs
    val seen = logs.mapTo(mutableSetOf()) { it.turnId to it.text }
    val extra = live.entries.mapNotNull { entry ->
        if (reportId != null && (turnId.isEmpty() || entry.turnId != turnId)) return@mapNotNull null
        val kind = when (entry.kind) {
            CodexTeamThread.EntryKind.Task -> "task"
            CodexTeamThread.EntryKind.Reply -> "message"
            CodexTeamThread.EntryKind.ReasoningSummary -> if (summaries) "summary" else return@mapNotNull null
            CodexTeamThread.EntryKind.Plan -> "message"
            CodexTeamThread.EntryKind.Tool, CodexTeamThread.EntryKind.ToolResult -> "tool"
        }
        if (entry.text.isBlank() || !seen.add(entry.turnId to entry.text)) return@mapNotNull null
        if (kind == "tool" && logs.any { it.turnId == entry.turnId && it.kind == "tool" && entry.text in it.text }) return@mapNotNull null
        CodexTeamLog(id, kind, "", entry.text, 0L, turnId = entry.turnId)
    }
    return logs + extra
}

@Composable
internal fun TeamMemberHost(vm: AIAgentViewModel, sessionId: String, members: TeamMembers, summaries: Boolean) {
    val selected by vm.teamMember.collectAsStateWithLifecycle()
    val selection = selected?.takeIf { it.sessionId == sessionId } ?: return
    val id = selection.threadId
    val reportId = selection.reportId
    val latest = members.firstOrNull { it.first == id }?.second ?: return
    val snapshot = if (reportId == null) latest else key(sessionId, id, reportId) {
        val report by remember(vm, selection) { vm.teamReport(sessionId, id, reportId) }
            .collectAsStateWithLifecycle(initialValue = null)
        report
    }
    if (snapshot == null) return
    key(sessionId, id, reportId) {
        val historical = reportId != null && (snapshot.turnId != latest.turnId ||
            (snapshot.turnId.isBlank() && snapshot.startedAt != latest.startedAt))
        val agent = if (historical && snapshot.active()) snapshot.copy(status = "unknown") else snapshot
        val saved by remember(vm, sessionId, id) { vm.teamLog(sessionId, id) }.collectAsStateWithLifecycle(initialValue = emptyList())
        var live by remember { mutableStateOf<CodexTeamThread?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        val member = sessionId to id
        val actions by vm.memberActions.entries.collectAsStateWithLifecycle()
        val state = actions[member] ?: MemberActionState()
        var historyOnly by remember { mutableStateOf(false) }
        LaunchedEffect(refresh, agent.status, agent.turnId, agent.startedAt, historical) {
            historyOnly = false
            live = null
            loading = true
            try {
                if (!historical && (agent.active() || refresh != 0)) live = vm.teamThread(sessionId, id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                historyOnly = true
            } finally {
                loading = false
            }
        }
        val entries = remember(saved, live, summaries, agent.turnId, historical) {
            memberTimeline(id, saved, live.takeUnless { historical }, summaries, reportId, agent.turnId)
        }
        val turn = live?.takeIf { !historical && agent.active() && it.status == "active" &&
            (agent.turnId.isEmpty() || agent.turnId == it.turnId) }?.turnId
        val delivery = if (!state.busy && !state.turnId.isNullOrEmpty() && agent.turnId.isNotEmpty() &&
            state.turnId != agent.turnId && state.delivery != MemberDelivery.Unconfirmed) MemberDelivery.Idle else state.delivery
        val stopped = delivery == MemberDelivery.StopRequested && state.turnId == turn
        val direct = !stopped && turn != null && live?.acceptsInput == true
        val notice = if (historical) 0 else when (delivery) {
            MemberDelivery.Sending -> R.string.team_sending
            MemberDelivery.Stopping -> R.string.team_stopping
            MemberDelivery.Relayed -> R.string.team_forwarded
            MemberDelivery.Delivered -> R.string.team_direct_sent
            MemberDelivery.DeliveredWithoutLog -> R.string.team_sent_log_failed
            MemberDelivery.StopRequested -> R.string.team_stop_sent
            MemberDelivery.Unconfirmed -> R.string.team_change_failed
            MemberDelivery.Idle -> when {
                historyOnly -> R.string.team_history_only
                direct -> R.string.team_direct_title
                live != null && entries.size > saved.size -> R.string.team_live_history
                else -> 0
            }
        }
        TeamMemberPage(id, agent, entries, direct = direct, canStop = turn != null && !stopped,
            busy = loading || (!historical && state.busy), needsReview = state.delivery == MemberDelivery.Unconfirmed,
            historical = historical,
            notice = if (notice == 0) "" else stringResource(notice),
            onBack = vm::closeTeamMember, onRefresh = { vm.memberActions.clearNotice(member); refresh++ },
            draft = state.draft, onDraft = { vm.memberActions.draft(member, it) },
            onSend = { vm.submitMemberAction(sessionId, id, turn.takeIf { direct }, members.mentionName(id, agent), false) },
            onStop = { vm.submitMemberAction(sessionId, id, turn, members.mentionName(id, agent), true) })
    }
}
