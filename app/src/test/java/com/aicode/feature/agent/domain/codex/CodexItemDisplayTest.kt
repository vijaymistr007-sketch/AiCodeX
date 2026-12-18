package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CodexItemDisplayTest {
    private fun obj(source: String) = Json.parseToJsonElement(source).jsonObject

    @Test fun mcpKeepsUsefulFieldsAndNestedFailure() {
        val display = mcpDisplay(obj("""{
            "server":"docs","tool":"lookup","arguments":{"q":"guide","headers":{"custom":"hidden"},"nested":[{"api_key":"hidden","page":2}]},
            "result":{"isError":true,"content":[{"type":"text","text":"try again"},{"type":"image","data":"hidden"}],
            "structuredContent":{"count":1,"authToken":"hidden","_meta":{"user":"hidden"}}}
        }"""))
        assertEquals("mcp__docs__lookup", display.name)
        assertEquals(obj("""{"q":"guide","nested":[{"page":2}]}"""), obj(display.args))
        assertTrue(display.failed)
        assertTrue(display.text.contains("try again"))
        assertTrue(display.text.contains("count"))
        assertFalse(display.text.contains("hidden"))
    }

    @Test fun errorsProgressAndBounds() {
        val display = mcpDisplay(obj("""{"arguments":"bad","error":{"message":"timeout"}}"""))
        assertTrue(display.failed)
        assertTrue(display.text.contains("timeout"))
        assertEquals("{}", display.args)
        assertEquals("sync\n2/4", mcpProgressText(obj("""{"message":"sync","progress":2,"total":4}""")))
        assertFalse(mcpProgressText(obj("""{"message":"Authorization: Bearer hidden"}""")).contains("hidden"))
        val long = "paragraph ".repeat(2000)
        val bounded = mcpDisplay(buildJsonObject {
            put("arguments", buildJsonObject { repeat(20) { put("field$it", long) } })
            put("result", buildJsonObject { put("content", long) })
        })
        obj(bounded.args)
        assertTrue(bounded.args.length <= 4096)
        assertTrue(bounded.text.length in 1..8192)
    }

    @Test fun reasoningOnlyUsesSummaryAndOmitsBinaryAndFormValues() {
        val text = codexTurnText(obj("""{"items":[
            {"type":"reasoning","summary":["summary line"],"text":"hidden","content":["hidden"],"encryptedContent":"hidden"},
            {"type":"reasoningSummary","text":"hidden"},
            {"type":"userMessage","content":[{"type":"text","text":"request"},{"type":"image","url":"hidden"}]},
            {"type":"dynamicToolCall","tool":"browser","arguments":{"action":"fill","value":"hidden"},"contentItems":[{"type":"inputText","text":"done"},{"type":"inputImage","imageUrl":"hidden"}]},
            {"type":"agentMessage","text":"data:image/png;base64,hidden"},
            {"type":"unknown","payload":"hidden"}
        ]}"""))
        listOf("summary line", "request", "附件", "browser", "fill", "done").forEach { assertTrue(it, text.contains(it)) }
        assertFalse(text.contains("hidden"))
    }

    @Test fun formatsChangesCommandsPlansHooksAndAgents() {
        val text = codexTurnText(obj("""{"items":[null,{},42,{"type":[]},
            {"type":"fileChange","changes":[null,{"path":"a.kt","kind":{"type":"update"},"diff":"+changed"}]},
            {"type":"commandExecution","command":"pwd","exitCode":0,"aggregatedOutput":"/repo"},
            {"type":"plan","plan":[{"step":"verify"}]},
            {"type":"hookPrompt","entries":[{"type":"warning","text":"notice"}]},
            {"type":"collabAgentToolCall","agentsStates":{"child":{"message":"ready"}}},
            {"type":"agentMessage","text":"answer"}],"error":{"message":"interrupted"}}"""))
        listOf("a.kt", "+changed", "pwd", "退出码 0", "/repo", "verify", "notice", "ready", "answer", "interrupted").forEach {
            assertTrue(it, text.contains(it))
        }
    }
}
