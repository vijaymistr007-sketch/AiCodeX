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
    ): List<String> = modelCatalog(baseUrl, apiKey, headers).keys.toList()

    internal suspend fun modelCatalog(baseUrl: String, apiKey: String, headers: Map<String, String>) =
        withContext(Dispatchers.IO) { parseModels(execute(buildRequest(baseUrl, apiKey, headers))) }

    internal fun parseModels(root: JsonObject): Map<String, CodexModelProfile?> = buildMap {
        val data = root["data"] as? JsonArray ?: invalidResponse()
        for (entry in data) {
            val model = entry as? JsonObject ?: invalidResponse()
            val id = model.text("id") ?: invalidResponse()
            if (get(id) == null) put(id, model.metadata())
        }
    }

    private fun JsonObject.metadata(): CodexModelProfile? {
        val sources = listOfNotNull(this, get("metadata") as? JsonObject, get("model_info") as? JsonObject)
        fun section(key: String) = sources.firstNotNullOfOrNull { it[key] as? JsonObject }
        val limits = section("limit") ?: section("limits")
        val pricing = section("pricing")
        val cost = section("cost")
        val capabilities = section("capabilities")
        val modes = section("architecture") ?: section("modalities")
        fun value(vararg keys: String) = (sources + listOfNotNull(capabilities)).firstNotNullOfOrNull { obj ->
            keys.firstNotNullOfOrNull { obj[it]?.takeUnless { v -> v == JsonNull } }
        }
        fun strings(key: String, nested: String = key) = ((value(key) ?: modes?.get(nested)) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        fun window(key: String, vararg names: String) = ((value(*names) ?: limits?.get(key)) as? JsonPrimitive)
            ?.content?.toIntOrNull()?.takeIf { it > 0 }
        fun price(key: String, direct: String, camel: String, token: String, router: String): Double? {
            val million = value(direct, camel, "${direct}_per_million") ?: cost?.get(key) ?: pricing?.get(key)
            val raw = (million ?: value(token) ?: pricing?.get(router)) as? JsonPrimitive ?: return null
            val amount = raw.content.toBigDecimalOrNull()?.takeIf { it.scale() in -308..340 } ?: return null
            return (if (million == null) amount.scaleByPowerOfTen(6) else amount).toDouble()
                .takeIf { it.isFinite() && it >= 0 }
        }
        var reported = false
        fun flag(vararg names: String, fallback: Boolean? = null): Boolean {
            val result = (value(*names) as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: fallback
            if (result != null) reported = true
            return result == true
        }
        val efforts = ((value("efforts", "reasoning_efforts", "supported_reasoning_efforts", "supported_reasoning_levels", "supportedReasoningEfforts", "reasoningEfforts") as? JsonArray)
            .orEmpty().mapNotNull { (it as? JsonPrimitive)?.content ?: (it as? JsonObject)?.text("effort") })
            .intersect(setOf("none", "minimal", "low", "medium", "high", "xhigh", "max"))
        val parameters = strings("supported_parameters")
        val features = strings("capabilities")
        val disable = flag("can_disable", "canDisable", "can_disable_reasoning", fallback = true.takeIf { "none" in efforts })
        val reasoning = flag("reasoning", "supports_reasoning", fallback = true.takeIf {
            efforts.isNotEmpty() || disable || "reasoning" in features.orEmpty() ||
                parameters.orEmpty().any { it == "reasoning" || it == "reasoning_effort" }
        })
        val context = window("context", "context_window", "contextWindow", "context_length", "max_context_tokens", "contextLength")
        val profile = CodexModelProfile(
            contextWindow = context,
            inputWindow = window("input", "input_window", "inputWindow", "max_input_tokens", "input_token_limit"),
            outputWindow = window("output", "output_window", "outputWindow", "max_output_tokens", "output_token_limit", "max_completion_tokens")
                ?: (section("top_provider")?.get("max_completion_tokens") as? JsonPrimitive)?.content?.toIntOrNull()?.takeIf { it > 0 },
            inputPrice = price("input", "input_price", "inputPrice", "input_cost_per_token", "prompt"),
            outputPrice = price("output", "output_price", "outputPrice", "output_cost_per_token", "completion"),
            cacheRead = price("cache_read", "cache_read", "cacheRead", "cache_read_input_token_cost", "input_cache_read"),
            cacheWrite = price("cache_write", "cache_write", "cacheWrite", "cache_creation_input_token_cost", "input_cache_write"),
            imageInput = flag("image_input", "imageInput", "supports_vision", "supports_image_input", "vision",
                fallback = (strings("input_modalities") ?: strings("input_modalities", "input") ?: features)?.any { it == "image" || it == "vision" }),
            imageOutput = flag("image_output", "imageOutput", "supports_image_output",
                fallback = (strings("output_modalities") ?: strings("output_modalities", "output"))?.contains("image")),
            tools = flag("tools", "tool_call", "tool_calls", "supports_tool_calls", "supports_tools", "supports_function_calling",
                fallback = (parameters ?: features)?.contains("tools")),
            reasoning = reasoning, canDisable = reasoning && disable,
            efforts = if (reasoning) efforts - "none" else emptySet()
        )
        return profile.takeIf { reported || it != CodexModelProfile(tools = false, reasoning = false) }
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
