package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class CodexDynamicTools(pluginTools: List<JsonObject>) {
    private val plugins = buildMap<String, JsonObject> {
        for (spec in pluginTools) {
            val name = spec.string("name") ?: continue
            if (!name.startsWith("plugin__") || spec.hasNamespace()) continue
            if (spec["inputSchema"] !is JsonObject || spec.string("description") == null) continue
            putIfAbsent(name, spec)
        }
    }
    val browserSpecs = JsonArray(listOf(CodexBrowserTool.spec))
    val specs = JsonArray(listOf(CodexBrowserTool.spec) + plugins.values)

    fun parse(requestId: String, params: JsonObject): CodexEvent? {
        val name = params.string("tool") ?: return null
        if (name == "browser") return CodexBrowserTool.parse(requestId, params)
        if (name !in plugins || params.hasNamespace()) return null
        val threadId = params.string("threadId")?.takeIf { it.isNotBlank() } ?: return null
        val arguments = params["arguments"] as? JsonObject ?: return null
        return CodexEvent.PluginCall(threadId, requestId, name, arguments)
    }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.hasNamespace() = this["namespace"]?.let { it != JsonNull } == true
}
