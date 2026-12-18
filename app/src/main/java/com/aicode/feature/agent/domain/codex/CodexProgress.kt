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

internal fun agentProgress(item: JsonObject) = buildString {
    append(item.progressField("tool")).append(" · ").append(item.progressField("status"))
    val states = item["agentsStates"] as? JsonObject
    (item["receiverThreadIds"] as? JsonArray)?.forEach { receiver ->
        val id = (receiver as? JsonPrimitive)?.content ?: return@forEach
        val state = states?.get(id) as? JsonObject
        append("\n").append(id).append("  ").append(state?.progressField("status").orEmpty())
        state?.progressField("message")?.takeIf { it.isNotBlank() }?.let { append("\n").append(it) }
    }
}
