package com.aicode.feature.agent.domain.codex

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.buffer
import okio.source

internal fun providerRequest(body: JsonObject): JsonObject {
    val fields = body.toMutableMap()
    fields.remove("client_metadata")
    val model = (body["model"] as? JsonPrimitive)?.content.orEmpty()
    val tools = body["tools"] as? JsonArray
    // CLI 0.179.0 即使关闭动态工具仍会声明 message_user 等命名空间。
    if (tools != null && model.contains("deepseek", ignoreCase = true)) {
        fields["tools"] = JsonArray(tools.filter { tool ->
            when (((tool as? JsonObject)?.get("type") as? JsonPrimitive)?.content) {
                "custom", "function" -> true
                else -> false
            }
        })
    }
    return JsonObject(fields)
}

internal fun providerIdleMillis(args: List<String>): Long = args.lastOrNull {
    it.startsWith("model_providers.") && it.substringBefore('=').endsWith(".stream_idle_timeout_ms")
}?.substringAfter('=')?.toLongOrNull()?.coerceIn(1L, Int.MAX_VALUE.toLong()) ?: 90_000L

internal class CodexResponsesFilter(
    private val base: String,
    private val key: String,
    idleMillis: Long = 90_000L,
    private val report: (String) -> Unit = {}
) : Closeable {
    private val token = UUID.randomUUID().toString()
    private val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .readTimeout(idleMillis, TimeUnit.MILLISECONDS).build()
    private val peers = ConcurrentHashMap.newKeySet<Socket>()
    private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))

    fun start(args: List<String>, env: Map<String, String>): Pair<List<String>, Map<String, String>> {
        val index = args.indexOfFirst { it.startsWith("model_providers.") && it.contains(".base_url=") && it.substringBefore('=').endsWith(".base_url") }
        require(index >= 0)
        val local = args.toMutableList()
        local[index] = args[index].substringBefore('=') + "=\"http://127.0.0.1:${listener.localPort}\""
        thread(isDaemon = true, name = "CodexResponses") {
            while (!listener.isClosed) {
                val socket = runCatching { listener.accept() }.getOrNull() ?: break
                peers.add(socket)
                if (listener.isClosed || peers.size > 16) {
                    peers.remove(socket)
                    socket.close()
                    continue
                }
                thread(isDaemon = true, name = "CodexResponse") {
                    try {
                        socket.use { forward(it) }
                    } catch (_: Exception) {
                        // A disconnected CLI must not receive a second status line during SSE.
                    } finally {
                        peers.remove(socket)
                    }
                }
            }
        }
        return local to (env - "AICODE_CODEX_FILTER_BASE" + (ENV_KEY to token))
    }

    private fun forward(socket: Socket) {
        socket.soTimeout = 30_000
        val source = socket.source().buffer()
        val (method, path) = source.readUtf8LineStrict(8192).split(' ')
        require(method == "POST" && path in setOf("/responses", "/responses/compact"))
        val request = Request.Builder().url(base + path)
        var length = -1L
        var authorized = false
        var remaining = 65536L
        while (true) {
            val line = source.readUtf8LineStrict(remaining)
            if (line.isEmpty()) break
            remaining -= line.toByteArray().size + 2
            val name = line.substringBefore(':')
            val value = line.substringAfter(':').trim()
            when (name.lowercase()) {
                "authorization" -> authorized = value == "Bearer $token"
                "content-length" -> length = value.toLong()
                "transfer-encoding", "content-encoding" -> error("Unsupported encoding")
                "host", "connection", "accept-encoding", "proxy-authorization" -> Unit
                else -> request.addHeader(name, value)
            }
        }
        require(authorized && length in 1L..64L * 1024 * 1024)
        val body = Json.parseToJsonElement(source.readUtf8(length)).jsonObject
        val filtered = providerRequest(body).toString()
        val call = client.newCall(request.header("Authorization", "Bearer $key")
            .post(filtered.toRequestBody()).build())
        if (listener.isClosed) return
        val out = socket.getOutputStream()
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started) / 1_000_000L
        report("$path start")
        val response = try {
            call.execute()
        } catch (e: java.io.IOException) {
            report("$path headers ${e.javaClass.simpleName} ${elapsed()}ms")
            val detail = when (e) {
                is java.net.UnknownHostException -> "上游接口域名解析失败，请检查网络或 DNS。"
                is java.net.ConnectException -> "无法连接上游接口，请检查网络或代理。"
                is java.net.SocketTimeoutException -> "上游接口连接超时，请检查网络或供应商状态。"
                else -> "上游接口连接失败，请检查网络或供应商状态。"
            }
            val body = "{\"error\":{\"message\":\"$detail\"}}"
            out.write(("HTTP/1.1 502 Bad Gateway\r\nContent-Type: application/json\r\n" +
                "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body").toByteArray())
            return
        }
        response.use {
            val headers = buildString {
                append("HTTP/1.1 ${it.code} ${it.message}\r\nConnection: close\r\n")
                for ((name, value) in it.headers) {
                    if (name.lowercase() !in setOf("connection", "transfer-encoding", "keep-alive")) {
                        append("$name: $value\r\n")
                    }
                }
                append("\r\n")
            }
            out.write(headers.toByteArray())
            report("$path HTTP ${it.code} ${elapsed()}ms")
            try {
                val bytes = it.body?.byteStream()?.copyTo(out) ?: 0L
                report("$path EOF bytes=$bytes ${elapsed()}ms")
            } catch (e: java.io.IOException) {
                report("$path body ${e.javaClass.simpleName} ${elapsed()}ms")
                throw e
            }
        }
    }

    override fun close() {
        listener.close()
        peers.forEach { runCatching { it.close() } }
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
    }
}
