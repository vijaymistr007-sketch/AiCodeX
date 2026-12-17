package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object CodexBrowserTool {
    private val actions = setOf(
        "navigate", "click", "fill", "scroll", "getText", "getBackbone", "screenshot", "console", "handoff"
    )
    private val fields = setOf("action", "url", "selector", "value", "direction")

    val spec = buildJsonObject {
        put("name", "browser")
        put("description", "Use the built-in browser. Navigate with url, inspect with getBackbone, click or fill by selector (fill needs value), scroll by direction, or handoff for manual interaction.")
        put("inputSchema", buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                for (field in fields) {
                    put(field, buildJsonObject {
                        put("type", "string")
                        if (field == "action") put("enum", buildJsonArray { actions.forEach { add(JsonPrimitive(it)) } })
                    })
                }
            })
            put("required", buildJsonArray { add(JsonPrimitive("action")) })
            put("additionalProperties", false)
        })
    }

    fun parse(requestId: String, params: JsonObject): CodexEvent.BrowserCall? {
        if (params["tool"] != JsonPrimitive("browser")) return null
        if (params["namespace"] != null && params["namespace"] != JsonNull) return null
        val thread = (params["threadId"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        if (thread.isBlank()) return null
        val args = params["arguments"] as? JsonObject ?: return null
        if (args.any { (key, value) -> key !in fields || value !is JsonPrimitive || !value.isString }) return null
        val action = (args["action"] as? JsonPrimitive)?.content ?: return null
        if (action !in actions) return null
        if (action == "navigate" && (args["url"] as? JsonPrimitive)?.content.isNullOrBlank()) return null
        if ((action == "click" || action == "fill") && (args["selector"] as? JsonPrimitive)?.content.isNullOrBlank()) return null
        if (action == "fill" && "value" !in args) return null
        return CodexEvent.BrowserCall(thread, requestId, args)
    }

    fun result(success: Boolean, text: String, imageDataUrl: String? = null) = buildJsonObject {
        put("success", success)
        put("contentItems", buildJsonArray {
            add(buildJsonObject {
                put("type", "inputText")
                put("text", text)
            })
            if (!imageDataUrl.isNullOrBlank()) add(buildJsonObject {
                put("type", "inputImage")
                put("imageUrl", imageDataUrl)
            })
        })
    }
}
