package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.domain.model.ChatSession
import com.aicode.feature.agent.domain.model.TEAM_WORKFLOW
import com.aicode.feature.agent.presentation.WorkspaceSessionGroup
import com.aicode.feature.workspace.domain.model.WorkspaceRef
import com.aicode.feature.workspace.domain.model.WorkspaceSidebarPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceDragLayoutTest {
    private val a = WorkspaceRef("local", "a")
    private val b = WorkspaceRef("local", "b")
    private val c = WorkspaceRef("local", "c")

    @Test fun dragMovesOnlyWorkspaceRowsByStableIdentity() {
        val refs = listOf(a, b, c)
        assertEquals(listOf(b, c, a), moveWorkspaceRow(refs, a.stableKey, c.stableKey))
        assertEquals(listOf(c, a, b), moveWorkspaceRow(refs, c.stableKey, a.stableKey))
        assertSame(refs, moveWorkspaceRow(refs, "session", a.stableKey))
        assertSame(refs, moveWorkspaceRow(refs, a.stableKey, WorkspaceRef("remote", "a").stableKey))
    }

    @Test fun addingWorkspaceKeepsSavedOrderAndIncludesEmptyWorkspaces() {
        val preferences = WorkspaceSidebarPreferences("local", order = listOf("b", "a"), collapsed = setOf("a"))
        assertEquals(listOf(b, a, c), preferences.orderedRefs(listOf(a, b, c)))
    }

    @Test fun selectingAllIsScopedToCurrentWorkspaceIncludingGroupsAndChildren() {
        fun session(id: String) = ChatSession(id, id, 1L, 1L)
        val group = WorkspaceSessionGroup(a, "default", "/a", sessions = listOf(
            session("chat"), session("team").copy(workflowId = TEAM_WORKFLOW)
        ))
        val children = mapOf("chat" to listOf(session("child")), "other" to listOf(session("hidden")))
        assertEquals(listOf("chat", "child", "team"), drawerSessionIds(group, children))
        assertTrue(drawerSessionIds(null, children).isEmpty())
        assertTrue(drawerSessionIds(group.copy(ref = b, sessions = emptyList()), children).isEmpty())
    }
}
