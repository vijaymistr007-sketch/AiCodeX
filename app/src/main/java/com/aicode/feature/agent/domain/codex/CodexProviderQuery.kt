package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class CodexQueryRejected(message: String) : Exception(message)

object CodexProviderQuery {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun listModels(
        baseUrl: String,
        apiKey: String,
        headers: Map<String, String> = emptyMap(),
    ): List<String> = withContext(Dispatchers.IO) {
        val root = execute(buildRequest(baseUrl, apiKey, headers))
        val data = root["data"] as? JsonArray ?: invalidResponse()
        data.map { (it as? JsonObject)?.text("id") ?: invalidResponse() }.distinct()
    }

    suspend fun testModel(
        baseUrl: String,
        apiKey: String,
        model: String,
        headers: Map<String, String>,
        format: String,
    ): Long = withContext(Dispatchers.IO) {
        val request = buildRequest(baseUrl, apiKey, headers, model, format)
        val start = System.nanoTime()
        val root = execute(request)
        validateOutput(root, format)
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
    }

    internal fun buildRequest(
        baseUrl: String,
        apiKey: String,
        headers: Map<String, String>,
        model: String = "",
        format: String? = null,
    ): Request = try {
        val base = baseUrl.trim().toHttpUrl()
        require(base.username.isEmpty() && base.password.isEmpty() && base.fragment == null)
        val url = base.newBuilder()
        val request = Request.Builder().header("Accept", "application/json")
        val key = apiKey.trim()
        when (format) {
            "anthropic" -> request.header("x-api-key", key).header("anthropic-version", "2023-06-01")
            "gemini" -> request.header("x-goog-api-key", key)
            else -> if (key.isNotEmpty()) request.header("Authorization", "Bearer $key")
        }
        for ((name, value) in headers) {
            require(name.lowercase() !in setOf("host", "content-length", "transfer-encoding", "connection"))
            request.header(name, value)
        }
        if (format == null) {
            url.addPathSegment("models")
        } else {
            val id = model.trim()
            require(id.isNotEmpty())
            val prompt = "Reply only OK"
            val payload = when (format) {
                "responses" -> {
                    url.addPathSegment("responses")
                    JsonObject(mapOf("model" to JsonPrimitive(id), "input" to JsonPrimitive(prompt)))
                }
                "chat", "anthropic" -> {
                    url.addPathSegments(if (format == "chat") "chat/completions" else "messages")
                    val message = JsonObject(mapOf("role" to JsonPrimitive("user"), "content" to JsonPrimitive(prompt)))
                    JsonObject(buildMap {
                        put("model", JsonPrimitive(id))
                        put("messages", JsonArray(listOf(message)))
                        if (format == "anthropic") put("max_tokens", JsonPrimitive(64))
                    })
                }
                "gemini" -> {
                    val name = id.removePrefix("models/")
                    require(name.isNotBlank() && '/' !in name && ':' !in name)
                    url.addPathSegment("models").addPathSegment("$name:generateContent")
                    val part = JsonObject(mapOf("text" to JsonPrimitive(prompt)))
                    val content = JsonObject(mapOf("parts" to JsonArray(listOf(part))))
                    JsonObject(mapOf("contents" to JsonArray(listOf(content))))
                }
                else -> throw IllegalArgumentException()
            }
            request.post(payload.toString().toRequestBody("application/json".toMediaType()))
        }
        request.url(url.build()).build()
    } catch (_: IllegalArgumentException) {
        throw CodexQueryRejected("invalid request")
    }

    private fun execute(request: Request): JsonObject {
        val body = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw CodexQueryRejected("HTTP ${response.code}")
                response.body?.string().orEmpty()
            }
        } catch (e: CodexQueryRejected) {
            throw e
        } catch (_: Exception) {
            throw CodexQueryRejected("network error")
        }
        return parseResponse(body)
    }

    internal fun parseResponse(body: String): JsonObject {
        val root = try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: invalidResponse()
        if (root["error"] != null && root["error"] != JsonNull) invalidResponse()
        return root
    }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)
        ?.takeIf { it.isString && it.content.isNotBlank() }?.content

    private fun JsonObject.objects(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    internal fun validateOutput(root: JsonObject, format: String) {
        val valid = when (format) {
            "responses" -> ("status" !in root || root.text("status") == "completed") &&
                (root.text("output_text") != null || root.objects("output").any { item ->
                    item.objects("content").any { it.text("type") == "output_text" && it.text("text") != null }
                })
            "chat" -> root.objects("choices").any { (it["message"] as? JsonObject)?.text("content") != null }
            "anthropic" -> root.objects("content").any { it.text("type") == "text" && it.text("text") != null }
            "gemini" -> root.objects("candidates").any { candidate ->
                (candidate["content"] as? JsonObject)?.objects("parts")?.any { it.text("text") != null } == true
            }
            else -> false
        }
        if (!valid) invalidResponse()
    }

    private fun invalidResponse(): Nothing = throw CodexQueryRejected("invalid response")
}
