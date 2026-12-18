package com.aicode.feature.agent.domain.codex

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexTurnOwnershipTest {
    private val children = mapOf("child" to "child-turn", "sibling" to "sibling-turn")

    private fun owns(parent: String?, active: String?, children: Map<String, String>, thread: String, turn: String?) =
        ownsCodexTurn(parent, active, children, thread, turn)

    @Test fun mainThreadRequiresConfirmedActiveTurn() {
        assertTrue(owns("main", "current", children, "main", "current"))
        assertFalse(owns("main", null, children, "main", "current"))
        assertFalse(owns("main", "current", children, "main", "previous"))
        assertFalse(owns("main", null, children, "child", "child-turn"))
        assertFalse(owns(null, "current", children, "child", "child-turn"))
        assertFalse(owns("main", "current", mapOf("main" to "old"), "main", "old"))
    }

    @Test fun childTurnMustMatchItsOwnThread() {
        assertTrue(owns("main", "current", children, "child", "child-turn"))
        assertFalse(owns("main", "current", children, "child", "sibling-turn"))
        assertFalse(owns("main", "current", children, "child", "current"))
        assertFalse(owns("main", "current", children, "unknown", "current"))
    }

    @Test fun missingOrBlankTurnNeverMatches() {
        assertFalse(owns("main", null, children, "main", null))
        assertFalse(owns("main", "current", children, "unknown", null))
        assertFalse(owns("main", " ", children, "main", " "))
        assertFalse(owns("main", "current", mapOf("child" to ""), "child", ""))
    }
}
