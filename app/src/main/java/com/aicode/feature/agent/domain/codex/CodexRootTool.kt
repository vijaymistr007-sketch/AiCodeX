package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object CodexRootTool {
    const val NAME = "android_root"
    private const val MAX_COMMAND_LENGTH = 16_384

    val spec = buildJsonObject {
        put("name", NAME)
        put(
            "description",
            "Execute a command on the Android host as superuser after the user has enabled Root access in AiCodex settings. Use this only for host paths and Android system operations that are unavailable inside the Linux container. AiCodex can be set to confirm every call, automatically allow statically verified read-only commands inside the current workspace, or allow any Root command without a prompt. Follow the active permission mode. Pass one shell command string."
        )
        put("inputSchema", buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("command", buildJsonObject { put("type", "string") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("command")) })
            put("additionalProperties", false)
        })
    }

    fun parse(requestId: String, params: JsonObject): CodexEvent.RootCall? {
        if (params["tool"] != JsonPrimitive(NAME)) return null
        if (params["namespace"] != null && params["namespace"] != JsonNull) return null
        val thread = (params["threadId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() } ?: return null
        val arguments = params["arguments"] as? JsonObject ?: return null
        if (arguments.keys != setOf("command")) return null
        val command = (arguments["command"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() && it.length <= MAX_COMMAND_LENGTH && '\u0000' !in it } ?: return null
        val turn = (params["turnId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return CodexEvent.RootCall(thread, requestId, command, turn)
    }

    fun result(success: Boolean, text: String) = buildJsonObject {
        put("success", success)
        put("contentItems", JsonArray(listOf(buildJsonObject {
            put("type", "inputText")
            put("text", text)
        })))
    }
}
