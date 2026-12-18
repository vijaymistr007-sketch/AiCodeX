package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class CodexSseDiagnostics {
    private val line = ByteArray(16_384)
    private val data = StringBuilder()
    private val counts = linkedMapOf<String, Long>()
    private var size = 0
    private var afterCr = false
    private var skipped = false
    private var event: String? = null
    private var hasData = false
    var terminal = "missing"
        private set
    private var oversized = 0L

    fun accept(bytes: ByteArray, length: Int) {
        for (i in 0 until length) {
            val b = bytes[i]
            if (b.toInt() == 10 && afterCr) {
                afterCr = false
                continue
            }
            afterCr = b.toInt() == 13
            if (afterCr || b.toInt() == 10) {
                endLine()
                size = 0
            } else if (size < line.size) {
                line[size++] = b
            } else {
                skipped = true
            }
        }
    }

    private fun endLine() {
        if (size == 0) {
            if (skipped) oversized++
            if (hasData) {
                val type = event ?: if (skipped) "other" else dataType()
                counts[type] = (counts[type] ?: 0L) + 1
                when (type) {
                    "response.completed", "response.failed", "response.incomplete", "error" -> terminal = type
                    "done" -> if (terminal == "missing") terminal = type
                }
            }
            event = null
            data.setLength(0)
            hasData = false
            skipped = false
            return
        }
        val text = String(line, 0, size, Charsets.UTF_8)
        val value = text.substringAfter(':', "").removePrefix(" ")
        when (text.substringBefore(':')) {
            "event" -> event = value.takeIf { it in types }
            "data" -> {
                if (data.length + value.length + 1 > line.size) skipped = true
                if (!skipped) {
                    if (hasData) data.append('\n')
                    data.append(value)
                }
                hasData = true
            }
        }
    }

    private fun dataType(): String {
        val payload = data.toString().trim()
        if (payload == "[DONE]") return "done"
        if (!payload.startsWith('{') || payload.count { it == '{' || it == '[' } > 128) return "other"
        val obj = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
        return (obj?.get("type") as? JsonPrimitive)?.content?.takeIf { it in types } ?: "other"
    }

    fun summary(): String {
        val partial = size != 0 || hasData || event != null || skipped
        val events = counts.entries.joinToString(",") { "${it.key}:${it.value}" }
        return "SSE terminal=$terminal partial=$partial oversized=$oversized events=$events"
    }

    private companion object {
        val types = setOf("response.created", "response.in_progress", "response.output_item.added",
            "response.output_text.delta", "response.output_item.done", "response.completed",
            "response.failed", "response.incomplete", "error")
    }
}
