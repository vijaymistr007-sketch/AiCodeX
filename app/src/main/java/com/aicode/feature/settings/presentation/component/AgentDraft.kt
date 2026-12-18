package com.aicode.feature.settings.presentation.component

internal data class AgentDraft(
    val name: String = "",
    val description: String = "",
    val instructions: String = "",
    val model: String = "",
    val effort: String = "",
    val sandbox: String = "",
) {
    fun toToml(): String = buildString {
        fun field(key: String, value: String) {
            append(key).append(" = \"")
            for (c in value) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c < ' ' || c == '\u007f') {
                        append("\\u").append(c.code.toString(16).padStart(4, '0'))
                    } else append(c)
                }
            }
            appendLine('"')
        }
        field("name", name)
        field("description", description)
        field("developer_instructions", instructions)
        if (model.isNotEmpty()) field("model", model)
        if (effort.isNotEmpty()) field("model_reasoning_effort", effort)
        if (sandbox.isNotEmpty()) field("sandbox_mode", sandbox)
    }

    companion object {
        fun parse(text: String): AgentDraft? {
            val fields = mutableMapOf<String, String>()
            for (line in text.replace("\r\n", "\n").splitToSequence('\n')) {
                if (line.trim(' ', '\t').isEmpty()) continue
                val separator = line.indexOf('=')
                if (separator < 0) return null
                val key = line.substring(0, separator).trim(' ', '\t')
                val value = decode(line.substring(separator + 1).trim(' ', '\t')) ?: return null
                when (key) {
                    "name", "description", "developer_instructions" -> Unit
                    "model", "model_reasoning_effort", "sandbox_mode" -> if (value.isEmpty()) return null
                    else -> return null
                }
                if (fields.put(key, value) != null) return null
            }
            return AgentDraft(
                name = fields["name"] ?: return null,
                description = fields["description"] ?: return null,
                instructions = fields["developer_instructions"] ?: return null,
                model = fields["model"].orEmpty(),
                effort = fields["model_reasoning_effort"].orEmpty(),
                sandbox = fields["sandbox_mode"].orEmpty(),
            )
        }

        private fun decode(raw: String): String? {
            if (raw.length < 2 || raw.first() != '"' || raw.last() != '"') return null
            val result = StringBuilder()
            var i = 1
            while (i < raw.lastIndex) {
                val c = raw[i++]
                if (c == '"' || c == '\u007f' || (c < ' ' && c != '\t')) return null
                if (c != '\\') {
                    result.append(c)
                    continue
                }
                if (i == raw.lastIndex) return null
                when (val escape = raw[i++]) {
                    '"', '\\' -> result.append(escape)
                    'b' -> result.append('\b')
                    't' -> result.append('\t')
                    'n' -> result.append('\n')
                    'f' -> result.append('\u000c')
                    'r' -> result.append('\r')
                    'u', 'U' -> {
                        val end = i + if (escape == 'u') 4 else 8
                        if (end > raw.lastIndex) return null
                        val hex = raw.substring(i, end)
                        if (hex.any { it !in "0123456789abcdefABCDEF" }) return null
                        val code = hex.toIntOrNull(16) ?: return null
                        if (code in 0xd800..0xdfff || code > 0x10ffff) return null
                        result.appendCodePoint(code)
                        i = end
                    }
                    else -> return null
                }
            }
            return result.toString()
        }
    }
}
