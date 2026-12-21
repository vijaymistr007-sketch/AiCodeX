package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class CodexTeamLog(
    val threadId: String,
    val kind: String,
    val title: String,
    val text: String,
    val time: Long,
    val turnId: String = "",
    val reportId: String = ""
)

private const val TEXT_LIMIT = 4096
private const val STREAM_INTERVAL = 300L

internal fun JsonObject.teamText(key: String): String =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

internal fun JsonObject.teamBlocks(key: String): String {
    val value = get(key) ?: return ""
    val parts = value as? JsonArray ?: listOf(value)
    return buildString {
        for (part in parts.take(32)) {
            val text = when (part) {
                is JsonPrimitive -> part.takeIf { it.isString }?.content
                is JsonObject -> when (part.teamText("type")) {
                    "", "text", "inputText", "input_text", "summaryText", "summary_text" -> part.teamText("text")
                    else -> null
                }
                else -> null
            }
            if (text.isNullOrBlank()) continue
            if (isNotEmpty()) append("\n\n")
            append(text.take(TEXT_LIMIT))
            if (length >= TEXT_LIMIT) break
        }
    }
}

internal fun JsonObject.teamPaths(): List<String> = buildSet<String> {
    fun path(raw: String) {
        if (raw.isNotBlank()) add(codexDisplayText(raw).take(256))
    }
    when (val changes = get("changes")) {
        is JsonObject -> changes.keys.take(24).forEach(::path)
        is JsonArray -> for (value in changes.take(24)) {
            val change = value as? JsonObject ?: continue
            path(change.teamText("path").ifBlank { change.teamText("file").ifBlank { change.teamText("filename") } })
            val kind = change["kind"] as? JsonObject ?: continue
            path(kind.teamText("movePath").ifBlank { kind.teamText("move_path") })
        }
        else -> Unit
    }
}.toList()

internal val teamToolTypes = setOf(
    "commandExecution", "fileChange", "mcpToolCall", "dynamicToolCall", "collabAgentToolCall",
    "webSearch", "imageView", "imageGeneration"
)

internal class CodexTeamItem(private val thread: String, val kind: String, private val time: Long) {
    var last: CodexTeamLog? = null
        private set
    private var lastFlush = 0L
    private var message: StringBuilder? = null
    private var summary: CodexSummary? = null
    private var remaining = TEXT_LIMIT
    private var complete = false
    private var detail = ""
    private var durationMs: Long? = null

    fun update(text: String, title: String = ""): CodexTeamLog? {
        if (text.isBlank()) return null
        val log = CodexTeamLog(thread, kind, title, codexDisplayText(text), time)
        if (log == last) return null
        last = log
        return log
    }

    fun append(event: CodexEvent, now: Long): CodexTeamLog? {
        if (complete || remaining <= 0) return null
        when (event) {
            is CodexEvent.AgentMessageDelta -> {
                val part = event.delta.take(remaining)
                message = (message ?: StringBuilder()).append(part)
                remaining -= part.length
            }
            is CodexEvent.ReasoningDelta -> {
                val part = event.delta.take(remaining)
                val stream = summary ?: CodexSummary().also { summary = it }
                stream.append(event.copy(delta = part))
                remaining -= part.length.coerceAtLeast(1)
                if (part.isEmpty()) return null
            }
            else -> return null
        }
        if (last != null && now - lastFlush < STREAM_INTERVAL) return null
        lastFlush = now
        return update(streamText())
    }

    private fun streamText() = message?.toString() ?: summary?.toString().orEmpty()

    fun finish(finalText: String = ""): CodexTeamLog? {
        if (complete && finalText.isBlank()) return null
        val text = finalText.ifBlank { streamText() }
        message = null
        summary = null
        complete = true
        return update(text)
    }

    fun tool(item: JsonObject, done: Boolean, paths: List<String>, now: Long): CodexTeamLog? {
        if (complete && !done) return null
        val type = item.teamText("type")
        val tool = item.teamText("tool").ifBlank { item.teamText("name") }
        val name = when (type) {
            "mcpToolCall" -> if (tool.isBlank()) "" else "mcp__${item.teamText("server")}__$tool"
            "dynamicToolCall", "collabAgentToolCall" -> tool
            else -> type
        }.ifBlank { last?.title ?: type }
        val description = when (type) {
            "commandExecution" -> item.teamText("command")
            "fileChange" -> paths.joinToString("\n")
            "webSearch" -> item.teamText("query")
            "imageView", "imageGeneration" -> item.teamText("path").ifBlank { item.teamText("savedPath") }
            else -> ""
        }
        if (description.isNotBlank()) detail = codexDisplayText(description).take(2048)
        val exit = (item["exitCode"] as? JsonPrimitive)?.intOrNull
        val failed = (exit != null && exit != 0) || item["success"] == JsonPrimitive(false) ||
            item["isError"] == JsonPrimitive(true) || (item["error"] as? JsonObject) != null
        val status = if (failed) "failed" else item.teamText("status").ifBlank { if (done) "completed" else "inProgress" }
        if (done) {
            durationMs = (item["durationMs"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 }
                ?: if (!complete && last != null) (now - time).coerceAtLeast(0) else durationMs
        }
        val text = buildString {
            append(status)
            if (exit != null) append(" · exitCode=$exit")
            durationMs?.let { append(" · $it ms") }
            if (detail.isNotBlank()) append('\n').append(detail)
        }
        complete = done
        return update(text, codexDisplayText(name).take(160))
    }
}
