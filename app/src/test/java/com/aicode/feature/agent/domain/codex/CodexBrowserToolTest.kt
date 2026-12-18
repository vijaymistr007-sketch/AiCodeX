package com.aicode.feature.agent.domain.codex

import com.aicode.feature.agent.domain.tool.browser.BrowserWorkspaceToken
import com.aicode.feature.agent.presentation.run.BrowserGrant
import com.aicode.feature.agent.presentation.run.BrowserRequest
import com.aicode.feature.agent.presentation.run.browserArgumentFingerprint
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

    @Test fun restrictsArgumentsAndExports() {
        listOf("status", "screenshot", "getText", "getBackbone", "console", "listTabs").forEach { action ->
            assertEquals(true, BrowserRequest(json("""{"action":"$action"}""")).exports)
        }
        listOf("""{"action":"press","key":"javascript:alert()"}""",
            """{"action":"select","selector":"input"}""",
            """{"action":"navigate","url":"file:///etc/a.html"}""",
            """{"action":"navigate","url":"file:///root/workspace/%74oken.html"}""",
            """{"action":"screenshot","script":"foo"}""",
            """{"action":"closeTab"}""").forEach {
            assertEquals(true, runCatching { BrowserRequest(json(it)) }.isFailure)
        }
        listOf("""{"action":"press","key":"Enter"}""", """{"action":"reload"}""", """{"action":"back"}""",
            """{"action":"selectTab","tabId":"tab-1"}""", """{"action":"select","selector":"#a","value":"b"}""",
            """{"action":"newTab","url":"/root/workspace/index.html"}""").forEach {
            val call = CodexBrowserTool.parse("1", json("""{"threadId":"t","tool":"browser","arguments":$it}"""))
            assertEquals(false, BrowserRequest(requireNotNull(call).arguments).exports)
        }
    }

    @Test fun grantIsSpecificToThreadTokenOriginAndAction() {
        val args = json("""{"action":"fill","selector":"#name","value":"Ada"}""")
        val grant = BrowserGrant("s", "t", BrowserWorkspaceToken(), "https://example.org", "fill",
            browserArgumentFingerprint(args))
        val variants = setOf(grant, grant.copy(sessionId = "s2"), grant.copy(threadId = "child"),
            grant.copy(token = BrowserWorkspaceToken()), grant.copy(origin = "https://example.org:8443"),
            grant.copy(action = "screenshot"), grant.copy(arguments = browserArgumentFingerprint(json("""{"action":"fill","selector":"#name","value":"Grace"}"""))))
        assertEquals(7, variants.size)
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
