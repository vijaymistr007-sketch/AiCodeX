package com.aicode.feature.settings.presentation

import com.aicode.feature.agent.domain.codex.CodexBackend.CompactTarget
import kotlinx.serialization.json.*

internal data class TerminalPage(
    val target: CompactTarget? = null,
    val loading: Boolean = false,
    val rows: List<SessionTerminal> = emptyList(),
    val more: Boolean = false,
    val notice: String? = null
)

internal data class SessionTerminal(
    val processId: String,
    val command: String,
    val cwd: String,
    val pid: Long?,
    val cpu: Double?,
    val rssKb: Long?
)

internal fun JsonObject.toTerminalPage(target: CompactTarget): TerminalPage? {
    val data = this["data"] as? JsonArray ?: return null
    val rows = data.map { element ->
        val row = element as? JsonObject ?: return null
        fun field(key: String) = row[key] as? JsonPrimitive
        if ("threadId" in row && field("threadId")?.takeIf { it.isString }?.content != target.threadId) return null
        SessionTerminal(
            field("processId")?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: return null,
            field("command")?.contentOrNull ?: return null,
            field("cwd")?.contentOrNull ?: return null,
            field("osPid")?.longOrNull,
            field("cpuPercent")?.doubleOrNull,
            field("rssKb")?.longOrNull
        )
    }
    if (rows.distinctBy { it.processId }.size != rows.size) return null
    return TerminalPage(target, rows = rows, more = (this["nextCursor"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true)
}

internal data class CommandTerminal(val target: CompactTarget, val processId: String, val command: String) {
    fun matches(page: TerminalPage, selected: SessionTerminal): Boolean {
        if (page.target != target || selected.processId != processId || page.loading) return false
        val current = page.rows.singleOrNull { it.processId == processId } ?: return false
        return current.command == selected.command && current.cwd == selected.cwd && current.pid == selected.pid
    }
}

internal fun commandTerminal(owner: String?, target: CompactTarget, args: String?): CommandTerminal? {
    val obj = args?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return null
    fun field(name: String) = (obj[name] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
    if (field("sessionId")?.let { it != target.sessionId } == true || !target.matches(owner, field("threadId"))) return null
    return CommandTerminal(target, field("processId") ?: return null, field("command") ?: return null)
}
