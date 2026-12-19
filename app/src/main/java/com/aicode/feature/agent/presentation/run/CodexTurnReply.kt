package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.presentation.hasVisibleContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Only the last answer after tool use can settle a turn. Older providers omit phase. */
internal class CodexTurnReply {
    private var itemId: String? = null
    private var phase: String? = null
    private val body = StringBuilder()
    private var afterTool = false
    val length get() = body.length

    fun toolStarted() {
        afterTool = true
    }

    private fun select(id: String) {
        if (id == itemId) return
        itemId = id
        phase = null
        body.clear()
        afterTool = false
    }

    fun append(id: String, delta: String) {
        select(id)
        body.append(delta)
    }

    fun message(id: String, item: JsonObject) {
        select(id)
        item.string("phase")?.let { phase = it }
        // item/completed can contain a longer answer than the deltas received so far.
        item.string("text")?.takeIf { it.hasVisibleContent() }?.let { body.clear().append(it) }
    }

    fun result(): String? = if (afterTool || phase == "commentary" || phase == "partial_answer") null
        else body.toString().trim().takeIf { it.hasVisibleContent() }

    override fun toString() = body.toString()
}

internal fun completedTurnReply(turn: JsonObject?, expectedId: String): String? {
    if (turn == null || expectedId.isBlank() || turn.string("id") != expectedId || turn.string("status") != "completed") return null
    val items = turn["items"] as? JsonArray ?: return null
    val reply = CodexTurnReply()
    for ((index, value) in items.withIndex()) {
        val item = value as? JsonObject ?: continue
        val id = item.string("id") ?: index.toString()
        when (item.string("type")) {
            "agentMessage" -> reply.message(id, item)
            "plan" -> reply.append(id, item.string("text").orEmpty())
            "exitedReviewMode" -> reply.append(id, item.string("review").orEmpty())
            "commandExecution", "fileChange", "mcpToolCall", "dynamicToolCall", "collabAgentToolCall", "webSearch" -> reply.toolStarted()
        }
    }
    return reply.result()
}

internal class CodexStreamRefresh {
    private var lastUpdate: Long? = null
    fun ready(nowMs: Long, chars: Int, force: Boolean = false): Boolean {
        val interval = when {
            chars >= 16_384 -> 240L
            chars >= 4_096 -> 140L
            else -> 72L
        }
        val previous = lastUpdate
        if (!force && previous != null && nowMs - previous < interval) return false
        lastUpdate = nowMs
        return true
    }
}
