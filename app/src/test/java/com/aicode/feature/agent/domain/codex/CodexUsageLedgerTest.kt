package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodexUsageLedgerTest {
    private val ledger = CodexUsageLedger()
    private val last = CodexTokenUsage(10, 2, 4)

    @Test fun repeatedSnapshotsAndMultipleCalls() {
        val first = CodexEvent.TokenUsageUpdated("t", "a", CodexTokenUsage(100, 20, 40), last)
        ledger.update(first)
        ledger.update(first)
        ledger.update(first.copy(total = CodexTokenUsage(110, 22, 44)))
        ledger.update(first)
        assertEquals(CodexTokenUsage(20, 4, 8), ledger.take("t", "a"))
        assertNull(ledger.take("t", "a"))
        ledger.update(first.copy(turnId = "b", total = CodexTokenUsage(120, 24, 48)))
        assertEquals(last, ledger.take("t", "b"))
    }

    @Test fun threadIsolationAndWireFormat() {
        val counts = """{"inputTokens":10,"outputTokens":2,"cachedInputTokens":4,"reasoningOutputTokens":1,"totalTokens":12}"""
        val raw = """{"threadId":"t","turnId":"a","tokenUsage":{"last":$counts,"total":$counts}}"""
        fun parse(text: String) = parseTokenUsage(Json.parseToJsonElement(text).jsonObject)
        val event = requireNotNull(parse(raw))
        ledger.update(event)
        ledger.update(event.copy(threadId = "other"))
        assertEquals(last, ledger.take("other", "a"))
        assertEquals(last, ledger.take("t", "a"))
        assertNull(parse(raw.replace("10", "-1")))
        assertNull(parse(raw.replace("turnId", "missing")))
    }
}
