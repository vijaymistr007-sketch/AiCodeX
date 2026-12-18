package com.aicode.feature.agent.domain.codex

import java.net.ServerSocket
import java.net.InetAddress
import okio.buffer
import okio.source
import kotlin.concurrent.thread
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CodexResponsesFilterTest {
    @Test fun officialOpenAI() {
        for (url in listOf("https://api.openai.com/v1", "https://API.OPENAI.COM.:443/v1/",
            "https://chatgpt.com/backend-api/codex")) assertFalse(url, needsCodexMetadataFilter(url))
    }

    @Test fun deepSeekAndGateways() {
        for (url in listOf("https://api.deepseek.com/v1", "https://api.openai.com.example.org/v1",
            "https://api.openai.com:8443/v1", "http://127.0.0.1:8000/api.openai.com")) {
            assertTrue(url, needsCodexMetadataFilter(url))
        }
    }

    @Test fun deepSeekToolsAndMaxEffort() {
        fun body(model: String, tools: String) = Json.parseToJsonElement(
            """{"model":"$model","tools":[$tools],"reasoning":{"effort":"max"}}"""
        ) as kotlinx.serialization.json.JsonObject
        val allowed = """{"type":"function","name":"exec_command"},{"type":"custom","name":"apply_patch"}"""
        val all = """$allowed,{"type":"namespace","name":"message_user"},{"type":"tool_search"}"""
        val model = "vendor/DeepSeekV4.1-flash"
        assertEquals(body(model, allowed), providerRequest(body(model, all)))
        assertEquals(body("other", all), providerRequest(body("other", all)))
        assertEquals(listOf("", "none", "low", "high", "max"),
            CodexModelProfile(canDisable = true, efforts = setOf("low", "high", "max")).cliEfforts())
    }

    @Test fun idleTimeoutFollowsProvider() {
        assertEquals(90_000L, providerIdleMillis(emptyList()))
        assertEquals(600_000L, providerIdleMillis(listOf("-c", "model_providers.test.stream_idle_timeout_ms=600000")))
    }

    @Test fun stalledStreamReleasesCli() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { upstream ->
            val release = java.util.concurrent.CountDownLatch(1)
            val event = "data: partial\n\n"
            thread(isDaemon = true) {
                upstream.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.source().buffer()
                    while (input.readUtf8LineStrict().isNotEmpty()) Unit
                    input.skip(2L)
                    socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                        "Connection: close\r\n\r\n$event").toByteArray())
                    release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                }
            }
            try {
                val base = "http://127.0.0.1:${upstream.localPort}"
                CodexResponsesFilter(base, "test", 500L).use { filter ->
                    val (args, env) = filter.start(listOf("model_providers.test.base_url=\"$base\""), emptyMap())
                    val local = args.last().substringAfter('=').trim('"')
                    val request = URL("$local/responses").openConnection() as HttpURLConnection
                    request.readTimeout = 5000
                    request.doOutput = true
                    request.setRequestProperty("Authorization", "Bearer ${env.getValue(ENV_KEY)}")
                    request.outputStream.use { it.write("{}".toByteArray()) }
                    assertEquals(event, request.inputStream.bufferedReader().use { it.readText() })
                }
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun responsesRoundTrip() {
        val upstream = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val expected = """{"model":"deepseek","input":[{"client_metadata":"keep"}],"stream":true,"tools":[],"metadata":{"a":"b"}}"""
        val event = "data: [DONE]\n\n"
        thread(isDaemon = true) {
            upstream.accept().use { socket ->
                socket.soTimeout = 5000
                val input = socket.source().buffer()
                val line = input.readUtf8LineStrict()
                val headers = generateSequence { input.readUtf8LineStrict().takeIf { it.isNotEmpty() } }
                    .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                val body = input.readUtf8(headers.getValue("content-length").toLong())
                val ok = line.startsWith("POST /v1/responses ") &&
                    Json.parseToJsonElement(expected) == Json.parseToJsonElement(body) &&
                    headers["authorization"] == "Bearer upstream-test"
                val status = if (ok) "200 OK" else "400 Bad Request"
                socket.getOutputStream().write(("HTTP/1.1 $status\r\nContent-Type: text/event-stream\r\n" +
                    "Connection: close\r\n\r\n$event").toByteArray())
            }
        }
        try {
            val base = "http://127.0.0.1:${upstream.localPort}/v1"
            CodexResponsesFilter(base, "upstream-test").use { filter ->
                val (args, env) = filter.start(listOf("-c", "model_providers.test.base_url=\"$base\""), emptyMap())
                val local = args.last().substringAfter('=').trim('"')
                val request = URL("$local/responses").openConnection() as HttpURLConnection
                request.readTimeout = 5000
                request.doOutput = true
                request.setRequestProperty("Authorization", "Bearer ${env.getValue(ENV_KEY)}")
                request.outputStream.use { it.write((expected.dropLast(1) + ",\"client_metadata\":{}}").toByteArray()) }
                assertEquals(200, request.responseCode)
                assertEquals("text/event-stream", request.contentType)
                assertEquals(event, request.inputStream.bufferedReader().readText())
            }
        } finally {
            upstream.close()
        }
    }
}
