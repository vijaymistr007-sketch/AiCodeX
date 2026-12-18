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
