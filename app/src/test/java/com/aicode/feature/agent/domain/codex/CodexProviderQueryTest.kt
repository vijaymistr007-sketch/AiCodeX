package com.aicode.feature.agent.domain.codex

import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class CodexProviderQueryTest {
    private val query = CodexProviderQuery
    private val base = "https://provider.invalid/v1/"

    @Test fun listHeadersOverrideDefaultsWithoutDuplicates() {
        val request = query.buildRequest(base, "key", mapOf("authorization" to "custom", "X-Team" to "team"))
        assertEquals("GET", request.method)
        assertEquals("/v1/models", request.url.encodedPath)
        assertEquals(listOf("custom"), request.headers("Authorization"))
        assertEquals("team", request.header("X-Team"))
    }

    @Test fun probesUseSelectedModelAndProtocol() {
        val paths = mapOf("responses" to "responses", "chat" to "chat/completions",
            "anthropic" to "messages", "gemini" to "models/demo:generateContent")
        for ((format, path) in paths) {
            val request = query.buildRequest(base, "secret", mapOf("X-Team" to "team"), "demo", format)
            assertEquals("POST", request.method)
            assertEquals("/v1/$path", request.url.encodedPath)
            assertNull(request.url.query)
            assertEquals("team", request.header("X-Team"))
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            val body = query.parseResponse(buffer.readUtf8())
            if (format != "gemini") assertEquals("\"demo\"", body["model"].toString())
            when (format) {
                "gemini" -> assertEquals("secret", request.header("x-goog-api-key"))
                "anthropic" -> assertEquals("secret", request.header("x-api-key"))
                else -> assertEquals("Bearer secret", request.header("Authorization"))
            }
        }
    }

    @Test fun rejectsInvalidRequestsWithoutEchoingSecrets() {
        for (format in listOf("chat", "unknown")) {
            val headers = if (format == "chat") mapOf("X-Test" to "secret\nvalue") else emptyMap()
            val error = assertThrows(CodexQueryRejected::class.java) {
                query.buildRequest(base, "secret", headers, "demo", format)
            }
            assertEquals("invalid request", error.message)
            assertNull(error.cause)
        }
    }

    @Test fun requiresNonblankProtocolSpecificOutput() {
        val samples = mapOf(
            "responses" to """{"error":null,"output":[{"content":[{"type":"output_text","text":"OK"}]}]}""",
            "chat" to """{"choices":[{"message":{"content":"OK"}}]}""",
            "anthropic" to """{"content":[{"type":"text","text":"OK"}]}""",
            "gemini" to """{"candidates":[{"content":{"parts":[{"text":"OK"}]}}]}""",
        )
        for ((format, sample) in samples) {
            query.validateOutput(query.parseResponse(sample), format)
            for (body in listOf(sample.replace("OK", " "), "{}", "secret", """{"error":"secret"}""")) {
                val error = assertThrows(CodexQueryRejected::class.java) {
                    query.validateOutput(query.parseResponse(body), format)
                }
                assertEquals("invalid response", error.message)
                assertNull(error.cause)
            }
        }
    }
}
