package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexMcpBridgeTest {
    private val target = CodexBackend.CompactTarget("session", "thread")

    private fun accepts(
        current: CodexBackend.CompactTarget? = target, owner: String? = "session", thread: String? = "thread",
        turn: String? = "turn", active: String? = "turn", owns: Boolean = true
    ) = CodexMcpBridge.accepts(target, current, owner, thread, turn, active, owns)

    private fun output(json: String) = CodexMcpBridge.output(Json.parseToJsonElement(json).jsonObject)

    @Test fun rejectsChangedScopeAndExpiredTurns() {
        assertTrue(accepts())
        assertTrue(accepts(turn = null, active = null, owns = false))
        assertFalse(accepts(current = null))
        assertFalse(accepts(current = target.copy(threadId = "other")))
        assertFalse(accepts(owner = "other"))
        assertFalse(accepts(thread = "other"))
        assertFalse(accepts(turn = "", active = ""))
        assertFalse(accepts(active = null))
        assertFalse(accepts(active = "other"))
        assertFalse(accepts(owns = false))
    }

    @Test fun rejectsUnsafeNames() {
        assertTrue(CodexMcpBridge.validNames("local_1", null, "files.read"))
        assertFalse(CodexMcpBridge.validNames("local", " ", "read"))
        for (name in listOf("", " ", "a/b", "a b", "a\n", "x".repeat(129))) {
            assertFalse(CodexMcpBridge.validNames(name, null, "read"))
            assertFalse(CodexMcpBridge.validNames("local", null, name))
        }
    }

    @Test fun limitsAndRedactsModelResponseAndDisplay() {
        val json = """{"content":[{"type":"text","text":"ok"},{"type":"image","data":"YWJj","mimeType":"image/png"},{"type":"text","text":"Authorization: Bearer private-value"}],"structuredContent":{"count":3,"credentials":"hidden-value","base64":"c2Vj"},"isError":false}"""
        val result = output(json)
        assertFalse(result.failed)
        assertEquals(setOf("contentItems", "success"), result.response.keys)
        assertEquals(JsonPrimitive(true), result.response["success"])
        val block = (result.response["contentItems"] as JsonArray).single().jsonObject
        assertEquals(JsonPrimitive("inputText"), block["type"])
        assertEquals(JsonPrimitive(result.display), block["text"])
        assertTrue(result.display.contains("ok"))
        assertTrue(result.display.contains("count"))
        for (secret in listOf("YWJj", "private-value", "hidden-value", "c2Vj")) {
            assertFalse(result.display.contains(secret))
            assertFalse(result.response.toString().contains(secret))
        }
        val long = output("""{"content":[{"type":"text","text":"${"line ".repeat(4000)}tail"}]}""")
        assertTrue(long.display.length <= 8192)
        assertFalse(long.display.contains("tail"))
        assertFalse(long.response.toString().contains("tail"))
        assertFalse(output("""{"content":[],"structuredContent":{"binary":"YWJj"}}""").display.contains("YWJj"))
    }

    @Test fun normalizesStructuredOnlyAndRejectsMalformedContent() {
        val result = output("""{"content":null,"structuredContent":{"answer":42}}""")
        assertFalse(result.failed)
        assertTrue(result.response.toString().contains("42"))
        assertTrue(result.display.contains("42"))
        assertFalse(output("""{"content":[]}""").failed)
        for (json in listOf("{}", """{"content":null}""", """{"content":"private-value"}""", """{"error":{"message":"private-value"}}""")) {
            val failure = output(json)
            assertTrue(failure.failed)
            assertEquals(JsonPrimitive(false), failure.response["success"])
            assertFalse(failure.display.contains("private-value"))
            assertFalse(failure.response.toString().contains("private-value"))
        }
    }

    @Test fun recognizesToolAndStructuredErrors() {
        for (field in listOf(""""isError":true""", """"error":{"message":"password=private-value"}""",
            """"errors":["private-value"]""", """"structuredContent":{"isError":true}""")) {
            val result = output("""{"content":[],$field}""")
            assertTrue(result.failed)
            assertEquals(JsonPrimitive(false), result.response["success"])
            assertFalse(result.display.contains("private-value"))
        }
    }
}
