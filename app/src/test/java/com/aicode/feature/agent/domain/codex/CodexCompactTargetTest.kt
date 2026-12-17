package com.aicode.feature.agent.domain.codex

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexCompactTargetTest {
    private val target = CodexBackend.CompactTarget("local", "thread")

    @Test fun exactPairMatches() {
        assertTrue(target.matches("local", "thread"))
    }

    @Test fun switchedSessionOrRecreatedThreadIsRejected() {
        assertFalse(target.matches("other", "thread"))
        assertFalse(target.matches("local", "replacement"))
    }

    @Test fun missingOrBlankIdsAreRejected() {
        assertFalse(target.matches(null, "thread"))
        assertFalse(target.matches("local", null))
        assertFalse(target.copy(sessionId = " ").matches(" ", "thread"))
        assertFalse(target.copy(threadId = "").matches("local", ""))
    }
}
