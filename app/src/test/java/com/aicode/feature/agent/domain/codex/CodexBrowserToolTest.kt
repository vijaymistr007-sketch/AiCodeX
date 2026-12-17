package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodexBrowserToolTest {
    private fun json(value: String) = Json.parseToJsonElement(value).jsonObject

    @Test fun browserCallUsesRpcIdNotCallId() {
        val args = json("""{"action":"fill","selector":"#q","value":""}""")
        val params = json("""{"threadId":"t","callId":"c","tool":"browser","arguments":$args}""")
        assertEquals(CodexEvent.BrowserCall("t", "rpc-1", args), CodexBrowserTool.parse("rpc-1", params))
    }

    @Test fun rejectsUnsupportedToolsAndInvalidArguments() {
        val params = """{"threadId":"t","tool":"browser","arguments":{"action":"screenshot"}}"""
        assertNull(CodexBrowserTool.parse("1", json(params.replace("browser", "shell"))))
        assertNull(CodexBrowserTool.parse("1", json(params.replace("screenshot", "evaluate"))))
        assertNull(CodexBrowserTool.parse("1", json(params.replace("screenshot", "fill"))))
        assertNull(CodexBrowserTool.parse("1", json(params.replace("\"screenshot\"", "false"))))
    }

    @Test fun resultsUseDynamicToolContentItems() {
        assertEquals(
            json("""{"success":false,"contentItems":[{"type":"inputText","text":"failed"}]}"""),
            CodexBrowserTool.result(false, "failed")
        )
        val image = "data:image/png;base64,AA=="
        assertEquals(
            json("""{"success":true,"contentItems":[{"type":"inputText","text":"ok"},{"type":"inputImage","imageUrl":"$image"}]}"""),
            CodexBrowserTool.result(true, "ok", image)
        )
    }
}
