package com.aicode.feature.settings.presentation

import com.aicode.feature.agent.domain.codex.CodexBackend.CompactTarget
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CommandTerminalTest {
    private val target = CompactTarget("s", "t")
    private val args = """{"command":"run","threadId":"t","processId":"001"}"""
    private val childArgs = """{"sessionId":"s","parentThreadId":"t","threadId":"child","processId":"001","itemId":"i","command":"run"}"""
    private val row = SessionTerminal("001", "run", "/tmp", 42L, null, null)

    @Test fun requiresExactOwnerThreadAndStringProcessId() {
        assertEquals("001", commandTerminal("s", target, args)?.processId)
        assertNull(commandTerminal("s", target, args.replace("\"t\"", "\"child\"")))
        assertNull(commandTerminal("other", target, args))
        assertNull(commandTerminal("s", target.copy(threadId = "other"), args))
        assertNull(commandTerminal("s", target, args.replace("\"001\"", "1")))
        assertNull(commandTerminal("s", target, args.replace("001", " ")))
        assertNull(commandTerminal("s", target, "{}"))
        assertNull(commandTerminal("s", target, "bad"))
    }

    @Test fun childRequiresSessionRootAndItem() {
        val child = requireNotNull(commandTerminal("s", target, childArgs))
        assertEquals(target.copy(threadId = "child"), child.terminalTarget)
        assertEquals("i", child.itemId)
        assertNull(commandTerminal("other", target, childArgs))
        assertNull(commandTerminal("s", target, childArgs.replace("\"s\"", "\"other\"")))
        assertNull(commandTerminal("s", target, childArgs.replace("\"t\"", "\"other\"")))
        for (field in listOf("sessionId", "parentThreadId", "itemId")) {
            assertNull(commandTerminal("s", target, childArgs.replace(field, "missing")))
        }
    }

    @Test fun rejectsReusedIdsAndStaleSelections() {
        val selected = row.copy(itemId = "i")
        val child = requireNotNull(commandTerminal("s", target, childArgs))
        val page = TerminalPage(child.terminalTarget, rows = listOf(selected))
        assertTrue(child.matches(page, selected))
        assertFalse(child.matches(page.copy(target = target), selected))
        assertFalse(child.matches(page.copy(loading = true), selected))
        assertFalse(child.matches(page.copy(rows = listOf(selected, selected)), selected))
        val pinned = child.copy(original = selected)
        for (replacement in listOf(selected.copy(command = "other"), selected.copy(itemId = "new"), row)) {
            val refreshed = page.copy(rows = listOf(replacement))
            assertFalse(child.matches(refreshed, replacement))
            assertFalse(child.matches(refreshed, selected))
        }
        for (replacement in listOf(selected.copy(pid = 43L), selected.copy(pid = null), selected.copy(cwd = "/"))) {
            val refreshed = page.copy(rows = listOf(replacement))
            assertFalse(pinned.matches(refreshed, replacement))
            assertNull(refreshed.rechecked(child.terminalTarget, selected))
        }
        assertNull(page.rechecked(child.terminalTarget.copy(sessionId = "other"), selected))
        assertTrue(pinned.matches(page.copy(rows = listOf(selected.copy(rssKb = 100L))), selected))
    }

    @Test fun rechecksIdentityButAllowsResourceChanges() {
        val link = requireNotNull(commandTerminal("s", target, args))
        val page = TerminalPage(target, rows = listOf(row.copy(cpu = 5.0)))
        assertTrue(link.matches(page, row))
        val reused = row.copy(command = "other")
        assertFalse(link.matches(page.copy(rows = listOf(reused)), reused))
        assertFalse(link.matches(page.copy(rows = listOf(row.copy(itemId = "new"))), row))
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
        val identified = item.replace("{", """{"itemId":"i","osPid":42,""")
        assertEquals(row.copy(itemId = "i"), parse(identified)?.rows?.single())
        assertNull(parse(identified.replace("\"i\"", "1")))
        assertNull(parse(identified.replace("42", "false")))
        assertNull(parse("$item,$item"))
        assertNull(parse(item.replace("\"t\"", "\"other\"")))
    }
}
