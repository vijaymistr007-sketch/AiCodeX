package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*

internal data class RuntimeFeature(val name: String, val title: String, val description: String, val enabled: Boolean)

internal suspend fun runtimeFeatures(request: suspend (JsonObject) -> JsonObject): List<RuntimeFeature> {
    val pages = CodexCursors()
    val result = mutableListOf<RuntimeFeature>()
    do {
        val response = request(buildJsonObject {
            put("limit", 50)
            pages.next?.let { put("cursor", it) }
        })
        for (value in response.getValue("data").jsonArray) {
            val item = value.jsonObject
            if (item["stage"]?.jsonPrimitive?.content !in listOf("beta", "underDevelopment")) continue
            val name = item.getValue("name").jsonPrimitive.content
            result += RuntimeFeature(name, item["displayName"]?.jsonPrimitive?.contentOrNull ?: name,
                item["description"]?.jsonPrimitive?.contentOrNull.orEmpty(), item.getValue("enabled").jsonPrimitive.boolean)
        }
        check(pages.advance(response["nextCursor"]?.jsonPrimitive?.contentOrNull))
    } while (pages.next != null)
    return result.distinctBy { it.name }
}

internal fun migrationParams(items: List<JsonObject>): JsonObject = buildJsonObject {
    require(items.isNotEmpty())
    put("migrationItems", JsonArray(items))
}
