package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal data class CodexTeamThread(
    val threadId: String,
    val sessionId: String,
    val parentThreadId: String,
    val status: String,
    val turnId: String?,
    val acceptsInput: Boolean,
    val entries: List<Entry>
) {
    enum class EntryKind { Task, Reply, Tool, ToolResult, ReasoningSummary, Plan }

    data class Entry(val kind: EntryKind, val id: String, val text: String, val turnId: String = "")

    companion object {
        private val bearer = Regex("(?i)(\\bbearer\\s+)[^\\s,;]+")
        private val namedSecret = Regex(
            "(?i)(\\b[A-Z0-9_.-]*(?:API[-_ ]?KEY|TOKEN|SECRET|PASSWORD|AUTHORIZATION)\\b\\s*[:=]\\s*)[^\\s,;]+"
        )
        private val jsonSecret = Regex(
            "(?i)(\\\"[A-Z0-9_.-]*(?:API[-_ ]?KEY|TOKEN|SECRET|PASSWORD|AUTHORIZATION)\\\"\\s*:\\s*)\\\"[^\\\"]*\\\""
        )
        private val knownToken = Regex("(?i)\\b(?:sk-[A-Za-z0-9_-]+|gh[pousr]_[A-Za-z0-9_]+|xox[baprs]-[A-Za-z0-9-]+)\\b")
        private val dataImage = Regex("(?i)data:[^;\\s]+;base64,[A-Za-z0-9+/=]+")

        internal fun fromReadResponse(
            response: JsonObject,
            expectedSessionId: String,
            expectedThreadId: String,
            expectedParentThreadId: String
        ): CodexTeamThread {
            val thread = response["thread"] as? JsonObject
                ?: throw CodexException(message = "thread/read 未返回线程")
            val actualThreadId = text(thread, "id")
                ?: throw CodexException(message = "thread/read 未返回有效 thread.id")
            val actualSessionId = text(thread, "sessionId")
                ?: throw CodexException(message = "thread/read 未返回有效 sessionId")
            val actualParentThreadId = text(thread, "parentThreadId")
                ?: throw CodexException(message = "Codex 线程不是当前主线程的直属子线程")
            check(actualThreadId == expectedThreadId && actualSessionId == expectedSessionId &&
                actualParentThreadId == expectedParentThreadId) {
                "Codex 子线程归属不匹配"
            }
            val status = ((thread["status"] as? JsonObject)?.get("type") as? JsonPrimitive)?.content.orEmpty()
            val turns = thread["turns"] as? JsonArray ?: JsonArray(emptyList())
            val activeTurn = turns.asSequence()
                .mapNotNull { it as? JsonObject }
                .filter { text(it, "status") == "inProgress" }
                .singleOrNull()
            val turnId = activeTurn?.let { text(it, "id") }
            val acceptsInput = status == "active" &&
                primitive(thread, "canAcceptDirectInput") == JsonPrimitive(true) &&
                !turnId.isNullOrBlank()
            return CodexTeamThread(
                threadId = actualThreadId,
                sessionId = actualSessionId,
                parentThreadId = actualParentThreadId,
                status = status,
                turnId = turnId,
                acceptsInput = acceptsInput,
                entries = turns.takeLast(32).flatMap { turn -> entries(turn as? JsonObject ?: return@flatMap emptyList()) }
            )
        }

        internal fun redact(value: String): String = value.take(4096)
            .replace(dataImage, "[已隐藏]")
            .replace(bearer, "[已隐藏]")
            .replace(namedSecret) { "${it.groupValues[1]}[已隐藏]" }
            .replace(jsonSecret) { "${it.groupValues[1]}\"[已隐藏]\"" }
            .replace(knownToken, "[已隐藏]")
            .let(::codexDisplayText)

        private fun entries(turn: JsonObject): List<Entry> {
            val turnId = text(turn, "id").orEmpty()
            val items = turn["items"] as? JsonArray ?: return emptyList()
            return items.takeLast(128).flatMap { item ->
                entries(item as? JsonObject ?: return@flatMap emptyList(), turnId).map { it.copy(turnId = turnId) }
            }
        }

        private fun entries(item: JsonObject, turnId: String): List<Entry> {
            val id = text(item, "id") ?: turnId
            return when (text(item, "type")) {
                "userMessage" -> entry(EntryKind.Task, id, visibleText(item["content"]))
                "agentMessage" -> entry(EntryKind.Reply, id, text(item, "text"))
                "reasoning" -> entry(EntryKind.ReasoningSummary, id, visibleText(item["summary"]))
                "plan" -> entry(EntryKind.Plan, id, text(item, "text"))
                "commandExecution" -> entryPair(
                    EntryKind.Tool, id, text(item, "command"),
                    EntryKind.ToolResult, id, text(item, "aggregatedOutput")
                )
                "mcpToolCall" -> entryPair(
                    EntryKind.Tool, id, text(item, "tool"),
                    EntryKind.ToolResult, id, visibleText(item["result"] ?: item["error"])
                )
                "dynamicToolCall" -> entryPair(
                    EntryKind.Tool, id, text(item, "tool"),
                    EntryKind.ToolResult, id, visibleText(item["contentItems"])
                )
                "collabAgentToolCall" -> entryPair(
                    EntryKind.Tool, id, text(item, "tool"),
                    EntryKind.ToolResult, id, text(item, "prompt")
                )
                "subAgentActivity" -> entry(EntryKind.Tool, id, text(item, "kind"))
                "functionCallOutput" -> entry(EntryKind.ToolResult, id, visibleText(item["output"]))
                "fileChange" -> entry(EntryKind.Tool, id, "fileChange")
                else -> emptyList()
            }
        }

        private fun entry(kind: EntryKind, id: String, value: String?): List<Entry> =
            value?.takeIf { it.isNotBlank() }?.let { listOf(Entry(kind, id, redact(it))) }.orEmpty()

        private fun entryPair(
            firstKind: EntryKind, id: String, first: String?, secondKind: EntryKind, secondId: String, second: String?
        ): List<Entry> = entry(firstKind, id, first) + entry(secondKind, secondId, second)

        private fun text(obj: JsonObject, key: String): String? =
            (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun primitive(obj: JsonObject, key: String): JsonElement? = obj[key]

        private fun visibleText(value: JsonElement?): String? = when (value) {
            null, JsonNull -> null
            is JsonPrimitive -> value.contentOrNull
            is JsonArray -> value.mapNotNull { visibleText(it) }.filter { it.isNotBlank() }.joinToString("\n").ifBlank { null }
            is JsonObject -> {
                val preferred = listOf("text", "output", "aggregatedOutput", "message", "content", "summary")
                    .mapNotNull { value[it] }
                    .mapNotNull { visibleText(it) }
                    .filter { it.isNotBlank() }
                if (preferred.isNotEmpty()) preferred.joinToString("\n") else null
            }
        }
    }
}
