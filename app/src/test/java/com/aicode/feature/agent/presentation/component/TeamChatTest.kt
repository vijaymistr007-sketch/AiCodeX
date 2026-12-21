package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.domain.codex.CodexTeamLog
import com.aicode.feature.agent.domain.codex.CodexTeamThread
import org.junit.Assert.*
import org.junit.Test

class TeamChatTest {
    @Test fun mentionIsBoundToCurrentRosterAndAmbiguousNamesUseIds() {
        val worker = AgentOutput("running", "", "review")
        val team = listOf("a" to worker, "b" to worker, "c" to worker.copy(name = "tests"))
        assertEquals("c", teamMentionTarget("@tests check this", team))
        assertEquals("", teamMentionTarget("@review check this", team))
        assertEquals("b", team.mentionName("b", worker))
        assertEquals("b", teamMentionTarget("@b check this", team))
        assertEquals("lead", teamMentionTarget("@主代理 继续", team))
        assertEquals("all", teamMentionTarget("@所有人 汇报", team))
        assertNull(teamMentionTarget("see @review", team))
        assertNull(teamMentionTarget("@app/src/file.kt", team))
    }

    @Test fun openingPreviousReportNeverShowsNewTurnToolsOrReplies() {
        val old = CodexTeamLog("a", "tool", "read", "old tool", 1L, "one", "first")
        val entries = listOf(old, old.copy(text = "new tool", turnId = "two", reportId = "second"),
            old.copy(text = "other parent", reportId = "another"))
        val live = CodexTeamThread("a", "team", "lead", "active", "two", true, listOf(
            CodexTeamThread.Entry(CodexTeamThread.EntryKind.Reply, "m", "new reply", "two")
        ))
        assertEquals(listOf(old), reportTools(entries, "first", "one"))
        assertEquals(listOf(old), memberTimeline("a", entries, live, true, "first", "one"))
        assertEquals(4, memberTimeline("a", entries, live, true).size)
    }

    @Test fun onlySelectedMemberAppearsAndSummaryVisibilityAppliesToBothSources() {
        val message = CodexTeamLog("a", "message", "", "done", 1L)
        val logs = listOf(message, message.copy(threadId = "b", text = "other"), message.copy(kind = "summary", text = "public"))
        val live = CodexTeamThread("a", "team", "lead", "active", "turn", true, listOf(
            CodexTeamThread.Entry(CodexTeamThread.EntryKind.Reply, "m", "done"),
            CodexTeamThread.Entry(CodexTeamThread.EntryKind.ReasoningSummary, "r", "extra"),
            CodexTeamThread.Entry(CodexTeamThread.EntryKind.Question, "q", "need confirmation")
        ))
        assertEquals(listOf("done", "need confirmation"), memberTimeline("a", logs, live, false).map { it.text })
        assertEquals(listOf("done", "public", "extra", "need confirmation"), memberTimeline("a", logs, live, true).map { it.text })
        assertEquals(listOf(message), memberTimeline("a", logs, live.copy(threadId = "b"), false))
    }
}
