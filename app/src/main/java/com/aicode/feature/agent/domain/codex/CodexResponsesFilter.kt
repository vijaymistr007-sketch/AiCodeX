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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Dns
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong
import okio.buffer
import okio.source

private const val COLLABORATION_NAMESPACE = "collaboration"
private const val COLLABORATION_PREFIX = "collaboration__"

internal fun providerRequest(body: JsonObject): JsonObject {
    val fields = body.toMutableMap()
    fields.remove("client_metadata")
    val model = (body["model"] as? JsonPrimitive)?.content.orEmpty()
    val deepSeek = model.contains("deepseek", ignoreCase = true)
    (body["input"] as? JsonArray)?.let { input ->
        fields["input"] = JsonArray(input.map { item ->
            val message = providerAgentMessage(item)
            if (deepSeek) flattenCollaborationCall(message) else message
        })
    }
    if (!deepSeek) return JsonObject(fields)

    (body["tools"] as? JsonArray)?.let { tools ->
        fields["tools"] = JsonArray(tools.flatMap { entry ->
            val tool = entry as? JsonObject ?: return@flatMap emptyList()
            when ((tool["type"] as? JsonPrimitive)?.content) {
                "custom", "function" -> listOf(tool)
                "namespace" -> {
                    if ((tool["name"] as? JsonPrimitive)?.content != COLLABORATION_NAMESPACE) return@flatMap emptyList()
                    (tool["tools"] as? JsonArray).orEmpty().mapNotNull { nested ->
                        val function = nested as? JsonObject ?: return@mapNotNull null
                        val type = (function["type"] as? JsonPrimitive)?.content
                            ?.takeIf { it == "custom" || it == "function" } ?: return@mapNotNull null
                        val name = (function["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                        JsonObject(function.toMutableMap().also {
                            it["type"] = JsonPrimitive(type)
                            it["name"] = JsonPrimitive(COLLABORATION_PREFIX + name)
                        })
                    }
                }
                else -> emptyList()
            }
        })
    }
    return JsonObject(fields)
}

// Codex v2 uses encrypted_content for plain task payloads even on providers without encrypted transport.
private fun providerAgentMessage(value: JsonElement): JsonElement {
    val item = value as? JsonObject ?: return value
    if (item["type"] != JsonPrimitive("agent_message")) return item
    val parts = item["content"] as? JsonArray ?: return item
    if (parts.isEmpty()) return item
    val text = parts.map { element ->
        val part = element as? JsonObject ?: return item
        val payload = when (part["type"]) {
            JsonPrimitive("input_text") -> part["text"]
            JsonPrimitive("encrypted_content") -> part["encrypted_content"]
            else -> return item
        }
        (payload as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return item
    }.joinToString("")
    return buildJsonObject {
        put("type", "message")
        put("role", "user")
        put("content", JsonArray(listOf(buildJsonObject {
            put("type", "input_text")
            put("text", text)
        })))
    }
}

private fun flattenCollaborationCall(value: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement {
    val item = value as? JsonObject ?: return value
    if ((item["type"] as? JsonPrimitive)?.content != "function_call" ||
        (item["namespace"] as? JsonPrimitive)?.content != COLLABORATION_NAMESPACE) return item
    val name = (item["name"] as? JsonPrimitive)?.content ?: return item
    return JsonObject(item.toMutableMap().also {
        it.remove("namespace")
        it["name"] = JsonPrimitive(COLLABORATION_PREFIX + name)
    })
}

internal fun providerResponseEvent(data: String): String = runCatching {
    val event = Json.parseToJsonElement(data)
    Json.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), restoreCollaborationCalls(event))
}.getOrDefault(data)

private fun restoreCollaborationCalls(value: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (value) {
    is JsonObject -> {
        val fields = value.mapValues { (_, child) -> restoreCollaborationCalls(child) }.toMutableMap()
        if ((fields["type"] as? JsonPrimitive)?.content == "function_call") {
            val name = (fields["name"] as? JsonPrimitive)?.content.orEmpty()
            if (name.startsWith(COLLABORATION_PREFIX)) {
                fields["name"] = JsonPrimitive(name.removePrefix(COLLABORATION_PREFIX))
                fields["namespace"] = JsonPrimitive(COLLABORATION_NAMESPACE)
            }
        }
        JsonObject(fields)
    }
    is JsonArray -> JsonArray(value.map(::restoreCollaborationCalls))
    else -> value
}

internal fun providerIdleMillis(args: List<String>): Long = args.lastOrNull {
    it.startsWith("model_providers.") && it.substringBefore('=').endsWith(".stream_idle_timeout_ms")
}?.substringAfter('=')?.toLongOrNull()?.coerceIn(1L, Int.MAX_VALUE.toLong()) ?: 90_000L

internal fun providerConnectionLimit(args: List<String>): Int = args.lastOrNull {
    it.startsWith("$CODEX_THREAD_LIMIT=")
}?.substringAfter('=')?.toIntOrNull()?.coerceIn(16, 101) ?: 16

internal class CodexResponsesFilter(
    private val base: String,
    private val key: String,
    private val idleMillis: Long = 90_000L,
    dns: Dns,
    private val report: (String) -> Unit = {}
) : Closeable {
    constructor(base: String, key: String, idleMillis: Long = 90_000L, report: (String) -> Unit = {}) :
        this(base, key, idleMillis, Dns.SYSTEM, report)

    private val token = UUID.randomUUID().toString()
    private val sequence = AtomicLong()
    @Volatile private var dnsFailureAt: Long? = null
    private val client = OkHttpClient.Builder().dns(dns).followRedirects(false).retryOnConnectionFailure(false)
        .readTimeout(idleMillis, TimeUnit.MILLISECONDS).build()
    private val peers = ConcurrentHashMap.newKeySet<Socket>()
    private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))

    fun start(args: List<String>, env: Map<String, String>): Pair<List<String>, Map<String, String>> {
        val index = args.indexOfFirst { it.startsWith("model_providers.") && it.contains(".base_url=") && it.substringBefore('=').endsWith(".base_url") }
        require(index >= 0)
        val connectionLimit = providerConnectionLimit(args)
        val local = args.toMutableList()
        local[index] = args[index].substringBefore('=') + "=\"http://127.0.0.1:${listener.localPort}\""
        thread(isDaemon = true, name = "CodexResponses") {
            while (!listener.isClosed) {
                val socket = runCatching { listener.accept() }.getOrNull() ?: break
                peers.add(socket)
                if (listener.isClosed || peers.size > connectionLimit) {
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
        val filtered = providerRequest(body).toString().toByteArray()
        val post = object : RequestBody() {
            override fun contentType() = null
            override fun contentLength() = filtered.size.toLong()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) { sink.write(filtered) }
        }
        if (listener.isClosed) return
        val out = socket.getOutputStream()
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started) / 1_000_000L
        val id = sequence.incrementAndGet()
        fun log(status: String) {
            runCatching { report("#$id $path $status ${elapsed()}ms") }
        }
        fun fail(detail: String) {
            val json = "{\"error\":{\"message\":\"$detail\"}}".toByteArray()
            out.write(("HTTP/1.1 502 Bad Gateway\r\nContent-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${json.size}\r\nConnection: close\r\n\r\n").toByteArray())
            out.write(json)
        }
        val dnsError = "上游接口域名解析失败，请检查网络或 DNS，稍后重试。"
        if (dnsFailureAt?.let { started - it < TimeUnit.SECONDS.toNanos(5) } == true) {
            log("headers dns_cooldown")
            return fail(dnsError)
        }
        log("start readTimeoutMs=$idleMillis")
        val response = try {
            client.newCall(request.header("Authorization", "Bearer $key")
                .header("Accept-Encoding", "identity").post(post).build()).execute()
        } catch (e: IOException) {
            val (reason, detail) = when (e) {
                is UnknownHostException -> {
                    dnsFailureAt = System.nanoTime()
                    "dns" to dnsError
                }
                is java.net.ConnectException -> "connect" to "无法连接上游接口，请检查网络或代理。"
                is SocketTimeoutException -> "timeout" to "等待上游接口响应头超时，请检查网络或供应商状态。"
                is javax.net.ssl.SSLException -> "tls" to "上游接口安全连接失败，请检查证书或代理。"
                else -> "io" to "上游接口连接失败，请检查网络或供应商状态。"
            }
            log("headers $reason")
            return fail(detail)
        }
        response.use {
            val responseModel = (body["model"] as? JsonPrimitive)?.content.orEmpty()
            val isSse = it.header("Content-Type")?.substringBefore(';')?.trim().equals("text/event-stream", true)
            val hasCollaborationTools = (body["tools"] as? JsonArray).orEmpty().any { tool ->
                (tool as? JsonObject)?.get("type") == JsonPrimitive("namespace") &&
                    (tool["name"] as? JsonPrimitive)?.content == COLLABORATION_NAMESPACE
            }
            val rewriteCollaboration = isSse && hasCollaborationTools && responseModel.contains("deepseek", ignoreCase = true)
            val headers = buildString {
                append("HTTP/1.1 ${it.code} ${it.message}\r\nConnection: close\r\n")
                for ((name, value) in it.headers) {
                    val excluded = setOf("connection", "transfer-encoding", "keep-alive") +
                        if (rewriteCollaboration) setOf("content-length") else emptySet()
                    if (name.lowercase() !in excluded) append("$name: $value\r\n")
                }
                append("\r\n")
            }
            log("headers HTTP ${it.code}")
            val sse = if (isSse) {
                CodexSseDiagnostics()
            } else null
            var bytes = 0L
            var lastRead = elapsed()
            var end = "downstream_error"
            try {
                out.write(headers.toByteArray())
                val stream = it.body?.byteStream() ?: return@use
                if (rewriteCollaboration && sse != null) {
                    val reader = stream.bufferedReader(Charsets.UTF_8)
                    while (true) {
                        val line = try {
                            reader.readLine()
                        } catch (e: IOException) {
                            end = if (e is SocketTimeoutException) "read_timeout" else "read_error"
                            throw e
                        } ?: run { end = "EOF"; break }
                        lastRead = elapsed()
                        val outputLine = if (line.startsWith("data:")) {
                            val prefix = line.substringBefore("data:") + "data:"
                            val payload = line.substringAfter("data:").trimStart()
                            if (payload.isEmpty() || payload == "[DONE]") line else prefix + " " + providerResponseEvent(payload)
                        } else line
                        val encoded = "$outputLine\r\n".toByteArray(Charsets.UTF_8)
                        out.write(encoded)
                        bytes += encoded.size
                        val previous = sse.terminal
                        sse.accept(encoded, encoded.size)
                        if (previous != sse.terminal) log("SSE terminal=${sse.terminal} bytes=$bytes")
                    }
                } else {
                    val buffer = ByteArray(8192)
                    while (true) {
                        val n = try {
                            stream.read(buffer)
                        } catch (e: IOException) {
                            end = if (e is SocketTimeoutException) "read_timeout" else "read_error"
                            throw e
                        }
                        if (n < 0) {
                            end = "EOF"
                            break
                        }
                        lastRead = elapsed()
                        out.write(buffer, 0, n)
                        bytes += n
                        if (sse != null) {
                            val previous = sse.terminal
                            sse.accept(buffer, n)
                            if (previous != sse.terminal) log("SSE terminal=${sse.terminal} bytes=$bytes")
                        }
                    }
                }
            } finally {
                log("body $end eof=${end == "EOF"} bytes=$bytes idleMs=${elapsed() - lastRead} ${sse?.summary().orEmpty()}")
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
