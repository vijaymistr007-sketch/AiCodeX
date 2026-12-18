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
    val rssKb: Long?,
    val itemId: String? = null
)

internal fun TerminalPage.rechecked(target: CompactTarget, original: SessionTerminal): SessionTerminal? {
    if (loading || this.target != target) return null
    val current = rows.singleOrNull { it.processId == original.processId } ?: return null
    return current.takeIf {
        it.command == original.command && it.itemId == original.itemId &&
            it.cwd == original.cwd && it.pid == original.pid
    }
}

internal fun JsonObject.toTerminalPage(target: CompactTarget): TerminalPage? {
    val data = this["data"] as? JsonArray ?: return null
    val rows = data.map { element ->
        val row = element as? JsonObject ?: return null
        fun field(key: String) = row[key] as? JsonPrimitive
        if ("threadId" in row && field("threadId")?.takeIf { it.isString }?.content != target.threadId) return null
        val itemId = field("itemId")?.takeIf { it.isString && it.content.isNotBlank() }?.content
        if (row["itemId"] != null && row["itemId"] != JsonNull && itemId == null) return null
        val pid = field("osPid")?.longOrNull
        if (row["osPid"] != null && row["osPid"] != JsonNull && pid == null) return null
        SessionTerminal(
            field("processId")?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: return null,
            field("command")?.takeIf { it.isString }?.content ?: return null,
            field("cwd")?.takeIf { it.isString }?.content ?: return null,
            pid,
            field("cpuPercent")?.doubleOrNull,
            field("rssKb")?.longOrNull,
            itemId
        )
    }
    if (rows.distinctBy { it.processId }.size != rows.size) return null
    return TerminalPage(target, rows = rows, more = (this["nextCursor"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true)
}

internal data class CommandTerminal(
    val target: CompactTarget,
    val threadId: String,
    val processId: String,
    val command: String,
    val itemId: String? = null,
    val original: SessionTerminal? = null
) {
    val terminalTarget get() = target.copy(threadId = threadId)

    fun matches(page: TerminalPage, selected: SessionTerminal): Boolean {
        return selected.processId == processId && selected.command == command &&
            (itemId == null || selected.itemId == itemId) &&
            (original == null || page.rechecked(terminalTarget, original) != null) &&
            page.rechecked(terminalTarget, selected) != null
    }
}

internal fun commandTerminal(owner: String?, target: CompactTarget, args: String?): CommandTerminal? {
    val obj = args?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return null
    fun field(name: String) = (obj[name] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
    val threadId = field("threadId") ?: return null
    val processId = field("processId") ?: return null
    val command = field("command") ?: return null
    val session = field("sessionId")
    val parent = field("parentThreadId")
    val itemId = field("itemId")
    if (threadId != target.threadId && (session != target.sessionId || parent != target.threadId || itemId == null)) return null
    if ("sessionId" in obj && session != target.sessionId || "parentThreadId" in obj && parent != target.threadId ||
        "itemId" in obj && itemId == null || target.sessionId.isBlank() || owner != target.sessionId ||
        target.threadId.isBlank() || threadId.length > 128 || threadId.any { !(it.isLetterOrDigit() || it == '_' || it == '-') } ||
        processId.length > 256 || command.length > 8192) return null
    return CommandTerminal(target, threadId, processId, command, itemId)
}
