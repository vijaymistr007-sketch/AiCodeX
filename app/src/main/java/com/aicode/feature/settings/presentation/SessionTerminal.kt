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
        SessionTerminal(
            field("processId")?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: return null,
            field("command")?.contentOrNull ?: return null,
            field("cwd")?.contentOrNull ?: return null,
            field("osPid")?.longOrNull,
            field("cpuPercent")?.doubleOrNull,
            field("rssKb")?.longOrNull
        )
    }
    return TerminalPage(target, rows = rows, more = this["nextCursor"] != JsonNull)
}
