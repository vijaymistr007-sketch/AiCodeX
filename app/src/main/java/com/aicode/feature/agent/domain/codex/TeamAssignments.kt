package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// v2 活动只带派发调用 ID。仅在通知入口提取任务文字，其他原生响应不进事件队列或数据库。
internal class TeamAssignments {
    private val tasks = linkedMapOf<Triple<String, String, String>, String>()

    fun capture(thread: String, params: JsonObject) {
        val item = params["item"] as? JsonObject ?: return
        if (item.teamText("type") != "function_call" || item.teamText("namespace") != "collaboration" ||
            item.teamText("name") != "spawn_agent") return
        val turn = params.teamText("turnId")
        val call = item.teamText("call_id")
        if (thread.isBlank() || turn.isBlank() || call.isBlank()) return
        val args = runCatching { Json.parseToJsonElement(item.teamText("arguments")) as? JsonObject }.getOrNull() ?: return
        val message = args.teamText("message").takeIf { it.isNotBlank() } ?: return
        tasks[Triple(thread, turn, call)] = codexDisplayText(message)
        if (tasks.size > 128) tasks.remove(tasks.keys.first())
    }

    fun attach(thread: String, turn: String?, item: JsonObject): JsonObject {
        if (turn == null || tasks.isEmpty() || item.teamText("type") != "subAgentActivity" ||
            item.teamText("kind") != "started") return item
        val task = tasks.remove(Triple(thread, turn, item.teamText("id"))) ?: return item
        return JsonObject(item + ("task" to JsonPrimitive(task)))
    }

    fun finish(thread: String, turn: String) {
        tasks.keys.removeAll { it.first == thread && it.second == turn }
    }
}
