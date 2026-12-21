package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*

internal fun reviewTarget(argument: String) = buildJsonObject {
    val value = argument.substringAfter(' ', "").trim()
    when (argument.substringBefore(' ')) {
        "" -> put("type", "uncommittedChanges")
        "branch", "commit" -> {
            require(value.isNotEmpty()) { "请填写分支或提交 ID" }
            val branch = argument.startsWith("branch ")
            put("type", if (branch) "baseBranch" else "commit")
            put(if (branch) "branch" else "sha", value)
        }
        else -> {
            put("type", "custom")
            put("instructions", argument)
        }
    }
}

private fun JsonObject.progressField(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun hookProgress(params: JsonObject): Pair<String, String>? {
    val run = params["run"] as? JsonObject ?: return null
    val id = run.progressField("id").takeIf { it.isNotBlank() } ?: return null
    val status = when (val value = run.progressField("status")) {
        "running" -> "运行中"
        "completed" -> "已完成"
        "blocked" -> "已阻止"
        "stopped" -> "已停止"
        "failed" -> "失败"
        else -> value
    }
    return id to buildString {
        append("Hook · ${run.progressField("eventName")} · $status")
        run.progressField("durationMs").toLongOrNull()?.let { append(" · $it ms") }
        run.progressField("statusMessage").takeIf { it.isNotBlank() }?.let { append("\n$it") }
        for (value in (run["entries"] as? JsonArray).orEmpty()) {
            val entry = value as? JsonObject ?: continue
            val text = entry.progressField("text")
            if (text.isNotBlank()) append("\n[${entry.progressField("kind")}] $text")
        }
    }
}

internal fun codexPlan(params: JsonObject): String? {
    val plan = params["plan"] as? JsonArray ?: return null
    var completed = 0
    val items = buildJsonArray {
        plan.forEachIndexed { index, value ->
            val step = value as? JsonObject ?: return@forEachIndexed
            val status = step.progressField("status")
            if (status == "completed") completed++
            add(buildJsonObject {
                put("id", index.toString())
                put("order", index)
                put("subject", step.progressField("step"))
                put("status", if (status == "inProgress") "in_progress" else status)
            })
        }
    }
    return buildJsonObject {
        put("total", items.size)
        put("completed", completed)
        put("items", items)
    }.toString()
}

internal fun childErrorText(message: String): String {
    val rejected = "media URLs are not allowed in encrypted_content"
    return if (message.contains(rejected, ignoreCase = true)) rejected else codexDisplayText(message)
}

internal class CodexChildProgress {
    data class Update(val threadId: String, val body: String, val failed: Boolean)

    private class Child {
        var name = ""
        var status = "running"
        var error = ""
        var lastFlush = 0L
        val messages = linkedMapOf<String, StringBuilder>()
    }

    private val children = mutableMapOf<String, Child>()

    fun observe(event: CodexEvent, parent: String): Update? {
        val item = when (event) {
            is CodexEvent.ItemStarted -> event.item
            is CodexEvent.ItemCompleted -> event.item
            else -> null
        }
        val activity = item?.takeIf { it.progressField("type") == "subAgentActivity" }
        val id = activity?.progressField("agentThreadId") ?: when (event) {
            is CodexEvent.TurnStarted -> event.threadId
            is CodexEvent.AgentMessageDelta -> event.threadId
            is CodexEvent.ItemCompleted -> if (event.item.progressField("type") == "agentMessage") event.threadId else return null
            is CodexEvent.TurnCompleted -> event.threadId
            is CodexEvent.TurnFailed -> event.threadId
            else -> return null
        }
        if (id == parent || id.isBlank() || id.any(Char::isWhitespace)) return null
        val child = children.getOrPut(id) { Child() }
        if (activity != null) {
            val name = activity.progressField("agentPath").substringAfterLast('/').take(120)
            val previous = child.status
            // A completed activity can follow a failed child turn. It signals termination, not success.
            when (activity.progressField("kind")) {
                "started", "interacted" -> Unit
                "completed" -> if (child.status == "running") child.status = "completed"
                "interrupted" -> if (child.status != "failed") child.status = "interrupted"
                else -> return null
            }
            if (previous == child.status && child.name == name && child.lastFlush != 0L) return null
            if (name.isNotBlank()) child.name = name
        } else when (event) {
            is CodexEvent.TurnStarted -> {
                if (child.lastFlush != 0L && child.status == "running") return null
                child.status = "running"
                child.error = ""
            }
            is CodexEvent.AgentMessageDelta -> {
                child.messages.getOrPut(event.itemId) { StringBuilder() }.append(event.delta)
                if (System.currentTimeMillis() - child.lastFlush < 300L) return null
            }
            is CodexEvent.ItemCompleted -> {
                val text = event.item.progressField("text")
                if (text.isNotBlank()) child.messages[event.item.progressField("id")] = StringBuilder(text)
            }
            is CodexEvent.TurnCompleted -> child.status = "completed"
            is CodexEvent.TurnFailed -> {
                child.status = if (event.interrupted) "interrupted" else "failed"
                child.error = childErrorText(event.message)
            }
            else -> return null
        }
        return snapshot(id, child)
    }

    fun finish(): List<Update> = children.mapNotNull { (id, child) ->
        if (child.status != "running" || child.lastFlush == 0L) return@mapNotNull null
        child.status = "unknown"
        snapshot(id, child)
    }

    private fun snapshot(id: String, child: Child): Update {
        child.lastFlush = System.currentTimeMillis()
        // Bound the payload before JSON encoding so the database byte cap cannot cut the snapshot in half.
        val output = (child.messages.values.joinToString("\n") + "\n" + child.error).trim().takeLast(22_000)
        val body = buildJsonObject {
            put("tool", child.name.ifBlank { "Codex" })
            put("status", child.status)
            putJsonObject("agents") {
                putJsonObject(id) {
                    put("name", child.name)
                    put("status", child.status)
                    put("message", output)
                }
            }
        }
        return Update(id, body.toString(), child.status == "failed")
    }
}

internal fun agentProgress(item: JsonObject): String {
    val states = item["agentsStates"] as? JsonObject
    val ids = linkedSetOf<String>()
    (item["receiverThreadIds"] as? JsonArray)?.forEach {
        (it as? JsonPrimitive)?.contentOrNull?.let(ids::add)
    }
    if (item["receiverThreadIds"] == null) states?.keys?.let(ids::addAll)
    return buildJsonObject {
        put("tool", item.progressField("tool"))
        put("status", item.progressField("status"))
        putJsonObject("agents") {
            for (id in ids) {
                if (id.isBlank()) continue
                val state = states?.get(id) as? JsonObject
                putJsonObject(id) {
                    put("status", state?.progressField("status").orEmpty())
                    put("message", state?.progressField("message").orEmpty())
                }
            }
        }
    }.toString()
}
