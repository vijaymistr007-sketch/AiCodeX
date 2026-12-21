package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// v2 的活动只有调用 ID，正文只从同一线程、回合和调用的协作工具中提取。
internal class TeamAssignments {
    private data class Message(val dispatch: Boolean, val text: String)
    private val tasks = linkedMapOf<Triple<String, String, String>, Message>()

    fun capture(thread: String, params: JsonObject) {
        val item = params["item"] as? JsonObject ?: return
        if (item.teamText("type") != "function_call" || item.teamText("namespace") != "collaboration" ||
            item.teamText("name") !in setOf("spawn_agent", "send_message", "followup_task")) return
        val turn = params.teamText("turnId")
        val call = item.teamText("call_id")
        if (thread.isBlank() || turn.isBlank() || call.isBlank()) return
        val args = runCatching { Json.parseToJsonElement(item.teamText("arguments")) as? JsonObject }.getOrNull() ?: return
        val message = args.teamText("message").takeIf { it.isNotBlank() } ?: return
        tasks[Triple(thread, turn, call)] = Message(item.teamText("name") == "spawn_agent", codexConversationText(message))
        if (tasks.size > 128) tasks.remove(tasks.keys.first())
    }

    fun attach(thread: String, turn: String?, item: JsonObject, completed: Boolean = false): JsonObject {
        if (turn == null || tasks.isEmpty() || item.teamText("type") != "subAgentActivity") return item
        val key = Triple(thread, turn, item.teamText("id"))
        val message = tasks[key] ?: return item
        val field = when {
            message.dispatch && item.teamText("kind") == "started" -> "task"
            !message.dispatch && completed && item.teamText("kind") == "interacted" -> "exchange"
            else -> return item
        }
        tasks.remove(key)
        return JsonObject(item + (field to JsonPrimitive(message.text)))
    }

    fun finish(thread: String, turn: String) {
        tasks.keys.removeAll { it.first == thread && it.second == turn }
    }
}
