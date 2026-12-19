package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexRootToolTest {
    @Test
    fun rootToolIsOnlyRegisteredWhenAccessIsEnabled() {
        val disabled = CodexDynamicTools(emptyList())
        val enabled = CodexDynamicTools(emptyList(), rootEnabled = true)

        assertFalse(disabled.specs.any { it == CodexRootTool.spec })
        assertTrue(enabled.specs.any { it == CodexRootTool.spec })
        assertNull(disabled.parse("request", requestParams("id -u")))
    }

    @Test
    fun parsesBoundRootCommand() {
        val call = CodexDynamicTools(emptyList(), rootEnabled = true)
            .parse("request", requestParams("ls -la /storage/emulated/0"))

        assertTrue(call is CodexEvent.RootCall)
        assertEquals("thread", (call as CodexEvent.RootCall).threadId)
        assertEquals("turn", call.turnId)
        assertEquals("ls -la /storage/emulated/0", call.command)
    }

    @Test
    fun rejectsBlankLongOrUnexpectedArguments() {
        val tools = CodexDynamicTools(emptyList(), rootEnabled = true)
        assertNull(tools.parse("request", requestParams(" ")))
        assertNull(tools.parse("request", requestParams("x".repeat(16_385))))
        assertNull(tools.parse("request", requestParams("id\u0000 -u")))
        val invalid = buildJsonObject {
            put("tool", CodexRootTool.NAME)
            put("threadId", "thread")
            put("arguments", buildJsonObject {
                put("command", "id -u")
                put("other", "value")
            })
        }
        assertNull(tools.parse("request", invalid))
    }

    private fun requestParams(command: String) = buildJsonObject {
        put("tool", CodexRootTool.NAME)
        put("threadId", "thread")
        put("turnId", "turn")
        put("arguments", buildJsonObject { put("command", command) })
    }
}
