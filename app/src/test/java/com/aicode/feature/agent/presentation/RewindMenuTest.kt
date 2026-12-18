package com.aicode.feature.agent.presentation

import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.presentation.component.RewindOption
import org.junit.Assert.*
import org.junit.Test

class RewindMenuTest {
    private val user = AgentMessageEntity("u", "s", "USER", "hello", 2)
    private val reply = user.copy(id = "a", role = "ASSISTANT", timestamp = 3)
    private val tool = reply.copy(id = "t", role = "TOOL", toolName = "codex.exec")
    private val later = user.copy(id = "next", timestamp = 4)

    @Test fun oldChatIgnoresEarlierToolsAndOnlyAllowsExplicitConversationRestore() {
        val menu = buildRewindMenu("s", "u", listOf(tool.copy(timestamp = 1), user, reply, later), false)!!
        assertEquals(RewindCodeState.NO_RECORDED_CHANGES, menu.code)
        assertEquals(listOf(RewindOption.RESTORE_CONVERSATION), RewindOption.entries.filter(menu.code::allows))
    }

    @Test fun uncertainHistoryNeverEnablesFileOperations() {
        for (row in listOf(tool, tool.copy(toolName = "codex.fileChange"), reply.copy(toolCallsJson = "[]"),
            reply.copy(isCompacted = true), reply.copy(isError = true))) {
            val menu = buildRewindMenu("s", "u", listOf(user, row), false)!!
            assertEquals(RewindCodeState.SNAPSHOT_UNAVAILABLE, menu.code)
            assertEquals(listOf(RewindOption.RESTORE_CONVERSATION), RewindOption.entries.filter(menu.code::allows))
        }
    }

    @Test fun snapshotMustStillMatchTheSelectedRange() {
        val rows = listOf(user, tool.copy(toolName = "codex.fileChange"))
        val menu = buildRewindMenu("s", "u", rows, true)!!
        assertTrue(RewindOption.entries.all(menu.code::allows))
        assertNotEquals(menu, buildRewindMenu("s", "u", rows, false))
        assertNotEquals(menu, buildRewindMenu("s", "u", rows + reply, true))
        assertEquals(RewindCodeState.SNAPSHOT_UNAVAILABLE, buildRewindMenu("s", "u", rows + later, true)!!.code)
    }

    @Test fun ambiguousOrInvalidTargetsAreRejected() {
        assertNull(buildRewindMenu("s", "u", listOf(user, reply.copy(timestamp = 2)), true))
        assertNull(buildRewindMenu("other", "u", listOf(user), true))
        assertNull(buildRewindMenu("s", "a", listOf(reply), true))
        assertNull(buildRewindMenu("s", "u", listOf(user.copy(isContextSummary = true)), true))
    }
}
