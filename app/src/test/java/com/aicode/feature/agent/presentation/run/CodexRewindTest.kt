package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.presentation.component.RewindOption.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CodexRewindTest {
    @Test fun failedRestoreNeverTruncates() = runBlocking {
        for (mode in listOf(RESTORE_CODE, RESTORE_CODE_AND_CONVERSATION)) {
            assertFalse(runRewind(mode, { false }) { error("unexpected truncate") })
        }
    }

    @Test fun combinedRequiresSuccessfulRestoreFirst() = runBlocking {
        val calls = mutableListOf<String>()
        assertTrue(runRewind(RESTORE_CODE_AND_CONVERSATION, { calls.add("restore") }) { calls.add("truncate") })
        assertEquals(listOf("restore", "truncate"), calls)
    }

    @Test fun independentModes() = runBlocking {
        assertTrue(runRewind(RESTORE_CONVERSATION, { error("unexpected write") }) {})
        assertTrue(runRewind(RESTORE_CODE, { true }) { error("unexpected truncate") })
    }

    @Test fun patchMustMatchOriginalExactly() {
        val diff = "@@ -2 +2 @@\n-old\n+new\n"
        assertEquals("first\nnew\n", expectedUpdate("first\nold\n", diff))
        assertNull(expectedUpdate("first\nmine\n", diff))
        assertNull(expectedUpdate("first\nold\n", diff + diff))
        assertNull(expectedUpdate("first\nold\n", diff.replace("+2", "+2,3")))
        assertFalse(CodexRewind("m", "/project").ready())
    }
}
