package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** 自定义供应商模型查询失败（地址无效、网络错误、HTTP 非 2xx、响应无法解析）。 */
class CodexQueryRejected(message: String) : Exception(message)

/**
 * 查询自定义供应商的模型列表：`GET {baseUrl}/models`，`Authorization: Bearer {apiKey}`，
 * 解析响应里的 `data[].id`。
 */
object CodexProviderQuery {

    private val json = Json { ignoreUnknownKeys = true }

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun listModels(baseUrl: String, apiKey: String): List<String> = withContext(Dispatchers.IO) {
        val url = baseUrl.trim().trimEnd('/') + "/models"
        val request = try {
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${apiKey.trim()}")
                .header("Accept", "application/json")
                .get()
                .build()
        } catch (e: IllegalArgumentException) {
            throw CodexQueryRejected("invalid request")
        }

        val response = try {
            client.newCall(request).execute()
        } catch (e: Exception) {
            throw CodexQueryRejected("network error")
        }

        response.use { resp ->
            if (!resp.isSuccessful) throw CodexQueryRejected("HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty()
            val root = try {
                json.parseToJsonElement(body) as? JsonObject
            } catch (e: Exception) {
                null
            } ?: throw CodexQueryRejected("invalid response")
            val data = root["data"] as? JsonArray ?: throw CodexQueryRejected("invalid response")
            data.map { element ->
                val id = (element as? JsonObject)?.get("id") as? JsonPrimitive
                id?.takeIf { it.isString && it.content.isNotBlank() }?.content
                    ?: throw CodexQueryRejected("invalid response")
            }.distinct()
        }
    }
}
