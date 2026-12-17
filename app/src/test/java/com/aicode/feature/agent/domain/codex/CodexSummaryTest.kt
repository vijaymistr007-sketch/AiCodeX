package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodexSummaryTest {
    private fun json(value: String) = Json.parseToJsonElement(value).jsonObject

    @Test fun publicPartsStreamInIndexOrder() {
        val summary = CodexSummary()
        val params = json("""{"itemId":"a","summaryIndex":1,"delta":"B"}""")
        summary.append(requireNotNull(parseSummaryEvent("item/reasoning/summaryPartAdded", "t", params)))
        assertEquals("", summary.toString())
        summary.append(requireNotNull(parseSummaryEvent("item/reasoning/summaryTextDelta", "t", params)))
        assertEquals("B", summary.toString())
        summary.append(CodexEvent.ReasoningDelta("t", "a", "A", 0))
        summary.append(CodexEvent.ReasoningDelta("t", "a", "!", 1))
        assertEquals("A\n\nB!", summary.toString())
    }

    @Test fun completionReconcilesPerItem() {
        val summary = CodexSummary()
        val delta = CodexEvent.ReasoningDelta("t", "a", "A", 0)
        summary.append(delta)
        val item = json("""{"summary":["AB","C"],"content":["private"]}""")
        repeat(2) { summary.complete("a", item) }
        summary.append(delta)
        summary.complete("b", json("""{"summary":["AB"]}"""))
        assertEquals("AB\n\nC\n\nAB", summary.toString())
    }

    @Test fun ignoresRawReasoning() {
        val params = json("""{"itemId":"a","delta":"private","content":["private"],"text":"private"}""")
        assertNull(parseSummaryEvent("item/reasoning/textDelta", "t", params))
        assertNull(parseSummaryEvent("item/reasoning/delta", "t", params))
        val summary = CodexSummary()
        summary.complete("a", params)
        assertEquals("", summary.toString())
    }
}
