package com.aicode.feature.agent.domain.codex

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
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

    @Test fun responsesRoundTrip() {
        val upstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val expected = """{"model":"deepseek","input":[{"client_metadata":"keep"}],"stream":true,"tools":[],"metadata":{"a":"b"}}"""
        val event = "data: [DONE]\n\n"
        upstream.createContext("/v1/responses") { exchange ->
            val body = exchange.requestBody.bufferedReader().readText()
            val ok = Json.parseToJsonElement(expected) == Json.parseToJsonElement(body) &&
                exchange.requestHeaders.getFirst("Authorization") == "Bearer upstream-test"
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(if (ok) 200 else 400, 0)
            exchange.responseBody.use { it.write(event.toByteArray()) }
        }
        upstream.start()
        try {
            val base = "http://127.0.0.1:${upstream.address.port}/v1"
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
            upstream.stop(0)
        }
    }
}
