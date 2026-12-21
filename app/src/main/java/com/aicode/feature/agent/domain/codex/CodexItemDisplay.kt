package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*

internal data class McpDisplay(val name: String, val args: String, val text: String, val failed: Boolean)

private const val HIDDEN = "[已隐藏]"
private val sensitive = Regex("""(?i)authorization|bearer\s+|basic\s+[A-Za-z0-9+/]{8}|cookie|password|passwd|secret|token|api[-_ ]?key|[?&](code|password|session|access_key)=|\b(key|pwd|auth)\s*[:=]|private[-_ ]?key|credential|headers?|encrypted|base64|access[-_]?key|session[-_]?id|client[-_]?secret|signature|x[-_]auth|raw[-_]?reasoning|sk-[\w-]{8}|gh[pousr]_|github_pat_|://[^/\s]+@|[?&](key|sig|auth)=|(?:^|\W)(auth|pwd)\W|[A-Za-z0-9+/=_-]{64}""")
private val privateField = Regex("""(?i)^(data|blob|bytes|image|audio|env|environment|_?meta(data)?|auth|pwd|key|reasoning|rawContent|inputSchema|outputSchema)$""")

private fun String.clip(limit: Int) = if (length <= limit) this else take(limit - 1) + "…"
internal fun codexDisplayText(value: String): String = redactedText(value.clip(4096))

private fun redactedText(sample: String) =
    if (sensitive.containsMatchIn(sample) || sample.contains("-----BEGIN")) HIDDEN else sample

private val codeLine = Regex(
    """(?i)^(?:[{}]|\[\s*\{|["'][\w.-]+["']\s*:|#!|(?:/\S+/)?(?:ba|z)?sh\s+-|(?:node|python3?)\s+(?:-|<<)|(?:const|let|var|val|fun|function|import|package|class|def)\s+[\w.]+[ (:=]|(?:diff --git|@@ |\+\+\+ |--- [ab]/)|(?:threadId|turnId|itemId|commandActions|availableDecisions|command)\s*[·:]|<[/!]?[\w-]+[ >]|at \S+\(\S+:\d+\))"""
)

internal fun codexConversationText(value: String): String {
    var fence: String? = null
    val body = value.clip(65_536).lineSequence().filter { line ->
        val s = line.trimStart()
        val marker = s.take(3)
        when {
            fence != null -> { if (marker == fence) fence = null; false }
            marker == "```" || marker == "~~~" -> { fence = marker; false }
            else -> !codeLine.containsMatchIn(s)
        }
    }.joinToString("\n").trim()
    return redactedText(body)
}

private fun JsonElement?.scalar() = (this as? JsonPrimitive)?.contentOrNull
private fun JsonObject.field(key: String) = this[key].scalar()?.takeIf { it.isNotBlank() }?.let(::codexDisplayText)
private fun JsonElement?.entriesList() = (this as? JsonArray)?.take(32).orEmpty()
private fun lines(vararg parts: String?) = parts.filterNotNull().filter { it.isNotBlank() }.joinToString("\n").clip(8192)
private fun JsonElement?.blocks(render: (JsonObject) -> String?): String = entriesList().mapNotNull {
    if (it is JsonObject) render(it) else it.scalar()?.let(::codexDisplayText)
}.joinToString("\n").clip(4096)

private fun JsonElement?.safeJson(): String {
    var remaining = 64
    fun visit(value: JsonElement, depth: Int): JsonElement {
        if (depth > 5 || --remaining < 0) return JsonPrimitive("…")
        return when (value) {
            is JsonObject -> buildJsonObject {
                val hideValue = value["action"].scalar() == "fill" || value.field("name") == HIDDEN || value.field("key") == HIDDEN
                for ((key, child) in value.entries.take(24)) {
                    if (remaining <= 0) break
                    if (hideValue && key.equals("value", ignoreCase = true)) continue
                    if (key.length > 80 || sensitive.containsMatchIn(key) || privateField.matches(key)) continue
                    put(key, visit(child, depth + 1))
                }
            }
            is JsonArray -> buildJsonArray {
                for (child in value.take(16)) {
                    if (remaining <= 0) break
                    add(visit(child, depth + 1))
                }
            }
            is JsonPrimitive -> if (value.isString) JsonPrimitive(codexDisplayText(value.content).clip(512))
                else if (value.content.length > 64) JsonNull else value
        }
    }
    val obj = when (this) {
        is JsonObject -> this
        is JsonPrimitive -> if (isString && content.length <= 4096 && content.trimStart().startsWith("{") && content.count { it == '{' || it == '[' } <= 64) {
            runCatching { Json.parseToJsonElement(content) as? JsonObject }.getOrNull()
        } else null
        else -> null
    } ?: return "{}"
    return visit(obj, 0).toString().takeIf { it.length <= 4096 } ?: "{\"truncated\":true}"
}

private fun String.argumentLines(): String {
    val obj = runCatching { Json.parseToJsonElement(this) as? JsonObject }.getOrNull() ?: return ""
    return obj.entries.joinToString("\n") { (key, value) -> "$key · ${value.scalar() ?: value}" }
}

private fun JsonElement?.errorText(): String? = when (this) {
    null, JsonNull -> null
    is JsonObject -> lines(field("code"), field("message"), field("additionalDetails")).ifBlank { "未知错误" }
    else -> scalar()?.let(::codexDisplayText)
}

private fun JsonElement?.contentText(): String = when (this) {
    is JsonPrimitive -> scalar()?.let(::codexDisplayText).orEmpty()
    is JsonObject -> field("text") ?: field("message").orEmpty()
    else -> blocks { part ->
        when (part.field("type")) {
            "text", "inputText", "outputText", "input_text", "output_text", null -> part.field("text") ?: part.field("message")
            "skill", "mention" -> lines(part.field("name"), part.field("path"))
            "resource" -> (part["resource"] as? JsonObject)?.field("text") ?: "[资源]"
            "reasoning", "encrypted" -> null
            else -> "[附件] " + (part.field("name") ?: part.field("path") ?: part.field("mimeType")).orEmpty()
        }
    }
}

internal fun mcpDisplay(item: JsonObject): McpDisplay {
    val result = item["result"] as? JsonObject
    val structured = result?.get("structuredContent") ?: item["structuredContent"]
    val sources = listOfNotNull(item, result, structured as? JsonObject) +
        (result?.get("content") ?: item["content"]).entriesList().filterIsInstance<JsonObject>()
    val error = sources.firstNotNullOfOrNull { it["error"].errorText() }
    val failed = error != null || sources.any { it["isError"].scalar() == "true" || it.field("status") == "failed" }
    val content = (result?.get("content") ?: item["content"] ?: item["result"]).contentText()
    val details = when (structured) {
        is JsonObject -> structured.safeJson().takeUnless { it == "{}" }
        else -> structured.contentText()
    }
    return McpDisplay(
        name = "mcp__${item.field("server")?.clip(100) ?: "unknown"}__${item.field("tool")?.clip(100) ?: "unknown"}",
        args = (item["arguments"] ?: item["args"]).safeJson(),
        text = lines(error?.let { "错误 · $it" }, content, details).ifBlank { if (failed) "调用失败" else item.field("status").orEmpty() },
        failed = failed
    )
}

internal fun mcpProgressText(params: JsonObject): String {
    val progress = params["progress"] as? JsonObject ?: params
    val count = progress.field("progress")?.let { current -> progress.field("total")?.let { "$current/$it" } ?: current }
    return lines(params.field("message") ?: progress.field("message"), count).clip(512)
}

private fun JsonObject.itemText(): String {
    val status = field("status")
    val error = this["error"].errorText()?.let { "错误 · $it" }
    return when (field("type")) {
        "userMessage" -> lines("你", this["content"].contentText().ifBlank { field("text").orEmpty() })
        "agentMessage" -> lines("Codex", field("text") ?: this["content"].contentText())
        "reasoning", "reasoningSummary" -> this["summary"].contentText().let { if (it.isBlank()) "" else lines("推理摘要", it) }
        "commandExecution" -> lines("终端", field("command"), field("cwd"), status, field("exitCode")?.let { "退出码 $it" }, error, field("aggregatedOutput") ?: field("output"))
        "fileChange", "diff", "turnDiff", "fileDiff" -> lines("文件修改", status, error, field("diff"), this["changes"].blocks {
            val kind = it["kind"] as? JsonObject
            lines(kind?.field("type") ?: it.field("kind"), it.field("path"), kind?.field("movePath"), it.field("diff"))
        })
        "mcpToolCall" -> mcpDisplay(this).let { lines(it.name, if (it.failed) "失败" else status, it.args.argumentLines(), it.text) }
        "collabAgentToolCall" -> lines("子代理", field("tool"), status, error, field("prompt"), this["receiverThreadIds"].contentText(),
            (this["agentsStates"] as? JsonObject)?.entries?.take(16)?.joinToString("\n") { (id, value) ->
                val state = value as? JsonObject
                lines(codexDisplayText(id), state?.field("status"), state?.field("message"))
            })
        "dynamicToolCall" -> lines("工具", field("namespace"), field("tool") ?: field("name"), status, if (field("success") == "false") "失败" else null, error,
            this["arguments"].safeJson().argumentLines(), (this["contentItems"] ?: this["result"]).contentText())
        "plan", "turnPlan" -> lines("计划", field("text"), field("explanation"), this["plan"].blocks { lines(it.field("status"), it.field("step")) })
        "hook", "hookRun", "hookPrompt" -> lines("Hook", field("eventName"), field("name"), status, field("text"), field("message"), field("output"), this["entries"].blocks { it.field("text") ?: it.field("message") }, error)
        "error" -> lines("错误", field("message") ?: error)
        "imageView", "imageGeneration", "attachment" -> lines("附件", field("name"), field("path"), field("savedPath"), status)
        "webSearch" -> lines("搜索", field("query"), status)
        else -> error.orEmpty()
    }
}

internal fun codexTurnText(turn: JsonObject): String = buildString {
    val items = turn["items"] as? JsonArray
    for (value in items.orEmpty().take(100)) {
        val text = (value as? JsonObject)?.itemText()?.takeIf { it.isNotBlank() } ?: continue
        if (length > 0) append("\n\n")
        append(text.clip(8192))
        if (length >= 24000) break
    }
    if ((items?.size ?: 0) > 100) append("\n…")
    if (length > 24000) { setLength(23999); append('…') }
    turn.field("diff")?.let { append("\n\n文件差异\n").append(it) }
    turn["error"].errorText()?.let { append("\n\n错误 · ").append(it.clip(2048)) }
}.trim().ifBlank { "本回合没有文本消息" }
