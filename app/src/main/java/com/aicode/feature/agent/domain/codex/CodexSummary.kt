package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

private fun JsonElement?.stringValue() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun parseSummaryEvent(method: String, threadId: String, params: JsonObject): CodexEvent.ReasoningDelta? {
    val id = params["itemId"].stringValue()?.takeIf { it.isNotBlank() } ?: return null
    val index = (params["summaryIndex"] as? JsonPrimitive)?.intOrNull
    val delta = when (method) {
        CodexMethods.SUMMARY_PART -> ""
        CodexMethods.SUMMARY_DELTA -> params["delta"].stringValue()?.takeIf { it.isNotEmpty() } ?: return null
        else -> return null
    }
    return CodexEvent.ReasoningDelta(threadId, id, delta, index)
}

internal class CodexSummary {
    private val items = linkedMapOf<String, java.util.SortedMap<Int, StringBuilder>>()
    private val completed = mutableSetOf<String>()

    fun append(event: CodexEvent.ReasoningDelta) {
        if (event.itemId in completed) return
        val parts = items.getOrPut(event.itemId) { sortedMapOf() }
        val last = if (parts.isEmpty()) 0 else parts.lastKey()
        val index = event.summaryIndex ?: if (event.delta.isEmpty() && parts[last]?.isNotEmpty() == true) last + 1 else last
        parts.getOrPut(index) { StringBuilder() }.append(event.delta)
    }

    fun complete(id: String, item: JsonObject) {
        completed.add(id)
        val summary = item["summary"] ?: return
        val parts = items.getOrPut(id) { sortedMapOf() }
        (summary as? JsonArray ?: listOf(summary)).forEachIndexed { index, part ->
            val text = part.stringValue() ?: (part as? JsonObject)?.get("text").stringValue()
            if (!text.isNullOrBlank()) parts[index] = StringBuilder(text)
        }
    }

    override fun toString() = items.values.asSequence().flatMap { it.values.asSequence() }
        .filter { it.isNotBlank() }.joinToString("\n\n")
}
