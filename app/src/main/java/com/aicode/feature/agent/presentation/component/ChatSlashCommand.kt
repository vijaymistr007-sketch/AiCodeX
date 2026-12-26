package com.aicode.feature.agent.presentation.component

/** Composer actions handled locally. Commands with arguments are handled by CodexSession. */
internal enum class ChatSlashCommand(vararg names: String) {
    COMPACT("/compact", "/compress"),
    USAGE("/usage", "/status"),
    MODEL("/model"),
    PERMISSIONS("/permissions"),
    NEW("/new");

    val commands = names.toList()
}

internal fun chatSlashCommand(text: String, hasAttachments: Boolean): ChatSlashCommand? {
    if (hasAttachments) return null
    val command = text.trim()
    return ChatSlashCommand.entries.firstOrNull { command in it.commands }
}

/** A completion can only replace a whole token ending at the cursor. */
internal fun slashQuery(text: String, cursor: Int): String? {
    if (cursor !in 1..text.length || (cursor < text.length && !text[cursor].isWhitespace())) return null
    val start = text.lastIndexOf('/', cursor - 1)
    if (start < 0 || (start > 0 && !text[start - 1].isWhitespace())) return null
    return text.substring(start, cursor).takeIf { it.none(Char::isWhitespace) }
}
