package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object CodexBrowserTool {
    private val actions = setOf(
        "navigate", "click", "fill", "scroll", "getText", "getBackbone", "screenshot", "console", "handoff",
        "search", "find", "links", "wait", "pageInfo", "forward", "reload", "back", "newTab", "listTabs", "selectTab", "closeTab", "select", "press", "status"
    )
    private val fields = setOf("action", "url", "selector", "value", "direction", "key", "tabId")

    val spec = buildJsonObject {
        put("name", "browser")
        put("description", "Use the built-in browser in the background. Omit unused fields. search opens Bing with a public search query in value. Read results with getBackbone or links. navigate/newTab accept HTTP(S) or current workspace HTML (~/workspace/index.html, /root/workspace/index.html, file:///root/workspace/index.html). Inspect with status/getBackbone/screenshot or pageInfo (headings, canvas, readiness, WebGPU API). find requires value for text count and snippets. links accepts optional value to filter visible HTTP(S) links without query or fragment. wait up to 9s for visible text (value) OR CSS (selector). console accepts optional value error/warning/debug/log. forward uses same-origin history. click/fill/select use selector; fill/select require value. press uses key. selectTab/closeTab require tabId from listTabs. Use handoff only for human interaction on an existing web page. Never supply credentials.")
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

    fun normalize(args: JsonObject): JsonObject? {
        if (args.keys.any { it !in fields }) return null
        val values = args.filterValues { it != JsonNull }
        if (values.values.any { it !is JsonPrimitive || !it.isString }) return null
        val action = (values["action"] as? JsonPrimitive)?.content ?: return null
        if (action !in actions) return null
        val normalized = JsonObject(values.filter { (key, value) ->
            value != JsonPrimitive("") || (key == "value" && (action == "fill" || action == "select")) ||
                (key == "selector" && action == "getText")
        })
        val value = (normalized["value"] as? JsonPrimitive)?.content
        val selector = (normalized["selector"] as? JsonPrimitive)?.content
        val valid = when (action) {
            "search", "find" -> !value.isNullOrBlank()
            "links" -> value == null || value.isNotBlank()
            "console" -> value == null || value in setOf("error", "warning", "debug", "log")
            "wait" -> (selector == null && !value.isNullOrBlank()) || (value == null && !selector.isNullOrBlank())
            else -> true
        }
        return normalized.takeIf { valid }
    }

    fun parse(requestId: String, params: JsonObject): CodexEvent.BrowserCall? {
        if (params["tool"] != JsonPrimitive("browser")) return null
        if (params["namespace"] != null && params["namespace"] != JsonNull) return null
        val thread = (params["threadId"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        if (thread.isBlank()) return null
        val args = normalize(params["arguments"] as? JsonObject ?: return null) ?: return null
        val action = (args["action"] as? JsonPrimitive)?.content ?: return null
        if (action in setOf("selectTab", "closeTab") && (args["tabId"] as? JsonPrimitive)?.content.isNullOrBlank()) return null
        if (action == "press" && (args["key"] as? JsonPrimitive)?.content.isNullOrBlank()) return null
        if (action == "select" && ("value" !in args || (args["selector"] as? JsonPrimitive)?.content.isNullOrBlank())) return null
        if (action in setOf("navigate", "newTab") && (args["url"] as? JsonPrimitive)?.content.isNullOrBlank()) return null
        if ((action == "click" || action == "fill") && (args["selector"] as? JsonPrimitive)?.content.isNullOrBlank()) return null
        if (action == "fill" && "value" !in args) return null
        val turn = (params["turnId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return CodexEvent.BrowserCall(thread, requestId, args, turn)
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
