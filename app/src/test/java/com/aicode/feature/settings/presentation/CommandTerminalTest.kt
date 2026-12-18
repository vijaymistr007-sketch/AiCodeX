package com.aicode.feature.settings.presentation

import com.aicode.feature.agent.domain.codex.CodexBackend.CompactTarget
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CommandTerminalTest {
    private val target = CompactTarget("s", "t")
    private val args = """{"command":"run","threadId":"t","processId":"001"}"""
    private val row = SessionTerminal("001", "run", "/tmp", 42L, null, null)

    @Test fun requiresExactOwnerThreadAndStringProcessId() {
        assertEquals("001", commandTerminal("s", target, args)?.processId)
        assertNull(commandTerminal("other", target, args))
        assertNull(commandTerminal("s", target.copy(threadId = "other"), args))
        assertNull(commandTerminal("s", target, args.replace("\"001\"", "1")))
        assertNull(commandTerminal("s", target, args.replace("001", " ")))
        assertNull(commandTerminal("s", target, "{}"))
        assertNull(commandTerminal("s", target, "bad"))
    }

    @Test fun rechecksIdentityButAllowsResourceChanges() {
        val link = requireNotNull(commandTerminal("s", target, args))
        val page = TerminalPage(target, rows = listOf(row.copy(cpu = 5.0)))
        assertTrue(link.matches(page, row))
        assertFalse(link.matches(page.copy(target = target.copy(sessionId = "other")), row))
        assertFalse(link.matches(page, row.copy(pid = 43)))
        assertFalse(link.matches(page, row.copy(command = "other")))
        assertFalse(link.matches(page, row.copy(processId = "1")))
        assertFalse(link.matches(page.copy(rows = emptyList()), row))
    }

    @Test fun rejectsAmbiguousAndForeignRows() {
        val item = """{"processId":"001","command":"run","cwd":"/tmp","threadId":"t"}"""
        fun parse(items: String) = Json.parseToJsonElement("""{"data":[$items]}""").jsonObject.toTerminalPage(target)
        assertEquals(false, parse(item)?.more)
        assertNull(parse("$item,$item"))
        assertNull(parse(item.replace("\"t\"", "\"other\"")))
    }
}
