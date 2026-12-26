package com.aicode.feature.agent.domain.codex

import java.net.ServerSocket
import java.net.InetAddress
import okio.buffer
import okio.source
import kotlin.concurrent.thread
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
        val collaboration = """{"type":"namespace","name":"collaboration","tools":[{"type":"function","name":"spawn_agent","parameters":{"type":"object"}},{"type":"function","name":"list_agents","parameters":{"type":"object"}}]}"""
        val all = """$allowed,{"type":"namespace","name":"message_user"},{"type":"tool_search"},$collaboration"""
        val model = "vendor/DeepSeekV4.1-flash"
        val filtered = providerRequest(body(model, all)).toString()
        assertTrue(filtered.contains("collaboration__spawn_agent"))
        assertTrue(filtered.contains("collaboration__list_agents"))
        assertFalse(filtered.contains("\"type\":\"namespace\""))
        assertFalse(filtered.contains("message_user"))
        assertEquals(body("other", all), providerRequest(body("other", all)))
        val restored = Json.parseToJsonElement(providerResponseEvent(
            """{"type":"response.output_item.done","item":{"type":"function_call","name":"collaboration__spawn_agent","call_id":"call_1"}}"""
        ))
        assertEquals("spawn_agent", restored.jsonObject["item"]?.jsonObject?.get("name")?.jsonPrimitive?.content)
        assertEquals("collaboration", restored.jsonObject["item"]?.jsonObject?.get("namespace")?.jsonPrimitive?.content)
        val call = Json.parseToJsonElement("""{"model":"$model","input":[{"type":"function_call","name":"spawn_agent","namespace":"collaboration","call_id":"call_1","arguments":"{}"}]}""") as kotlinx.serialization.json.JsonObject
        val flatCall = Json.parseToJsonElement("""{"model":"$model","input":[{"type":"function_call","name":"collaboration__spawn_agent","call_id":"call_1","arguments":"{}"}]}""")
        assertEquals(flatCall, providerRequest(call))
        assertEquals(listOf("", "none", "low", "high", "max"),
            CodexModelProfile(canDisable = true, efforts = setOf("low", "high", "max")).cliEfforts())
    }

    @Test fun deepSeekOnlyAcceptsApplyPatchAsCustomTool() {
        val allowed = """{"type":"custom","name":"apply_patch"},{"type":"function","name":"exec_command"}"""
        val other = """{"type":"custom","name":"exec"}"""
        val group = """{"type":"namespace","name":"collaboration","tools":[$other]}"""
        fun request(tools: String) = Json.parseToJsonElement("""{"model":"deepseek-flash","tools":[$tools]}""").jsonObject
        assertEquals(request(allowed), providerRequest(request("$allowed,$other,$group")))
    }

    @Test fun nativeChildTaskBecomesTextWithoutChangingReasoningOrToolResults() {
        val task = """{"type":"agent_message","author":"/root","recipient":"/root/git_inspection","content":[{"type":"input_text","text":"Message Type: NEW_TASK\nTask name: /root/git_inspection\nSender: /root\nPayload:\n"},{"type":"encrypted_content","encrypted_content":"Inspect files. https://example.org"}]}"""
        val expected = """{"type":"message","role":"user","content":[{"type":"input_text","text":"Message Type: NEW_TASK\nTask name: /root/git_inspection\nSender: /root\nPayload:\nInspect files. https://example.org"}]}"""
        val history = """{"type":"reasoning","encrypted_content":"opaque"},{"type":"function_call_output","call_id":"c1","output":"aborted"}"""
        for (model in listOf("deepseekv4.1-flash", "custom")) {
            fun request(item: String) = Json.parseToJsonElement("""{"model":"$model","input":[$history,$item]}""").jsonObject
            assertEquals(request(expected), providerRequest(request(task)))
        }
    }

    @Test fun unknownAgentPartsAreNotSilentlyDropped() {
        val body = Json.parseToJsonElement("""{"model":"deepseek","input":[{"type":"agent_message","content":[{"type":"input_text","text":"task"},{"type":"input_image","image_url":"test"}]}]}""").jsonObject
        assertEquals(body, providerRequest(body))
    }

    @Test fun forwardingAcceptsOneConnectionPerAgentIncludingParent() {
        assertEquals(16, providerConnectionLimit(emptyList()))
        assertEquals(16, providerConnectionLimit(nativeSubagentConfigArgs(1)))
        assertEquals(21, providerConnectionLimit(nativeSubagentConfigArgs(20)))
        assertEquals(101, providerConnectionLimit(nativeSubagentConfigArgs(100)))
    }

    @Test fun idleTimeoutFollowsProvider() {
        assertEquals(90_000L, providerIdleMillis(emptyList()))
        assertEquals(600_000L, providerIdleMillis(listOf("-c", "model_providers.test.stream_idle_timeout_ms=600000")))
    }

    @Test fun fragmentedEventsAreBoundedAndCountedOnce() {
        val observer = CodexSseDiagnostics()
        val stream = "event: secret\u001b[31m\r\ndata: {\"type\":\"private\"}\r\n\r\n" +
            "data: ${"x".repeat(100_000)}\n\n" +
            "event: response.completed\r\ndata:{\"type\":\"response.completed\"}\r\n\r\n" +
            "data:[DONE]\r\rdata: unfinished"
        for (b in stream.toByteArray()) observer.accept(byteArrayOf(b), 1)
        assertEquals("SSE terminal=response.completed partial=true oversized=1 events=other:2,response.completed:1,done:1",
            observer.summary())
    }

    @Test fun incompleteFrameDoesNotSignalSuccess() {
        val observer = CodexSseDiagnostics()
        val data = "data:{\"type\":\n data: ignored\ndata:\"response.failed\"}\n".toByteArray()
        observer.accept(data, data.size)
        assertTrue(observer.summary().contains("terminal=missing partial=true"))
        observer.accept(byteArrayOf(10), 1)
        assertEquals("response.failed", observer.terminal)
    }

    @Test fun rapidDnsFailuresReturnSafeErrorsWithoutAnotherLookup() {
        val lookups = java.util.concurrent.atomic.AtomicInteger()
        val dns = object : okhttp3.Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                lookups.incrementAndGet()
                throw java.net.UnknownHostException("private-host")
            }
        }
        val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val base = "http://private-host.invalid"
        CodexResponsesFilter(base, "private-key", dns = dns) { logs.add(it) }.use { filter ->
            val (args, env) = filter.start(listOf("model_providers.test.base_url=\"$base\""), emptyMap())
            val local = args.last().substringAfter('=').trim('"')
            repeat(2) {
                val request = URL("$local/responses").openConnection() as HttpURLConnection
                request.readTimeout = 5000
                request.doOutput = true
                request.setRequestProperty("Authorization", "Bearer ${env.getValue(ENV_KEY)}")
                request.outputStream.use { it.write("{\"input\":\"private-input\"}".toByteArray()) }
                assertEquals(502, request.responseCode)
                val error = request.errorStream.bufferedReader().use { it.readText() }
                assertTrue(error.contains("DNS"))
                assertFalse(error.contains("private"))
            }
            assertEquals(1, lookups.get())
            assertTrue(logs.any { it.startsWith("#2 /responses headers dns_cooldown") })
            assertFalse(logs.any { it.contains("private") })
        }
    }

    @Test fun stalledHeadersReturnSafeError() = stalledStream(true)

    @Test fun stalledStreamReleasesCli() = stalledStream(false)

    private fun stalledStream(stallHeaders: Boolean) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { upstream ->
            val release = java.util.concurrent.CountDownLatch(1)
            val event = "data: partial"
            val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
            thread(isDaemon = true) {
                upstream.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.source().buffer()
                    while (input.readUtf8LineStrict().isNotEmpty()) Unit
                    input.skip(2L)
                    if (!stallHeaders) socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                        "Connection: close\r\n\r\n$event").toByteArray())
                    release.await(10, java.util.concurrent.TimeUnit.SECONDS)
                }
            }
            try {
                val base = "http://127.0.0.1:${upstream.localPort}"
                CodexResponsesFilter(base, "test", 500L) { logs.add(it) }.use { filter ->
                    val (args, env) = filter.start(listOf("model_providers.test.base_url=\"$base\""), emptyMap())
                    val local = args.last().substringAfter('=').trim('"')
                    val request = URL("$local/responses").openConnection() as HttpURLConnection
                    request.readTimeout = 5000
                    request.doOutput = true
                    request.setRequestProperty("Authorization", "Bearer ${env.getValue(ENV_KEY)}")
                    request.outputStream.use { it.write("{}".toByteArray()) }
                    if (stallHeaders) {
                        assertEquals(502, request.responseCode)
                        assertTrue(request.errorStream.bufferedReader().use { it.readText() }.contains("响应头超时"))
                        assertTrue(logs.any { "headers timeout" in it })
                    } else {
                        assertEquals(event, request.inputStream.bufferedReader().use { it.readText() })
                        assertTrue(logs.any { "read_timeout eof=false" in it && "terminal=missing partial=true" in it })
                    }
                }
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun responsesRoundTrip() {
        val upstream = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val expected = """{"model":"deepseek","input":[{"client_metadata":"keep"}],"stream":true,"tools":[],"metadata":{"a":"b"}}"""
        val event = "data: ${"中".repeat(40_000)}\r\n\r\ndata: [DONE]\r\n\r\ndata:".toByteArray() + byteArrayOf(-1)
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
                    "Content-Length: ${event.size}\r\nConnection: close\r\n\r\n").toByteArray())
                socket.getOutputStream().write(event)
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
                assertArrayEquals(event, request.inputStream.use { it.readBytes() })
            }
        } finally {
            upstream.close()
        }
    }
}
