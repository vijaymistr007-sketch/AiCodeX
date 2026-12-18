package com.aicode.feature.agent.domain.codex

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexTurnOwnershipTest {
    private val children = mapOf("child" to "child-turn", "sibling" to "sibling-turn")

    @Test fun mainThreadRequiresConfirmedActiveTurn() {
        assertTrue(ownsCodexTurn("main", "current", false, children, "main", "current"))
        assertFalse(ownsCodexTurn("main", "current", true, children, "main", "current"))
        assertFalse(ownsCodexTurn("main", "current", false, children, "main", "previous"))
        assertFalse(ownsCodexTurn("main", null, false, children, "main", "current"))
    }

    @Test fun childTurnMustMatchItsOwnThread() {
        assertTrue(ownsCodexTurn("main", "current", false, children, "child", "child-turn"))
        assertFalse(ownsCodexTurn("main", "current", false, children, "child", "sibling-turn"))
        assertFalse(ownsCodexTurn("main", "current", false, children, "child", "current"))
        assertFalse(ownsCodexTurn("main", "current", false, children, "unknown", "current"))
    }

    @Test fun missingOrBlankTurnNeverMatches() {
        assertFalse(ownsCodexTurn("main", null, false, children, "main", null))
        assertFalse(ownsCodexTurn("main", "current", false, children, "unknown", null))
        assertFalse(ownsCodexTurn("main", " ", false, children, "main", " "))
        assertFalse(ownsCodexTurn("main", "current", false, mapOf("child" to ""), "child", ""))
    }
}
