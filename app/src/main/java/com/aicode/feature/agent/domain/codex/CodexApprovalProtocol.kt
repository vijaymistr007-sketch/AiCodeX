package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)
    ?.takeIf { it.isString && it.content.isNotBlank() }?.content

private fun JsonObject.questions(): List<CodexInputQuestion>? {
    val items = get("questions") as? JsonArray ?: return null
    val ids = mutableSetOf<String>()
    return items.map { item ->
        val q = item as? JsonObject ?: return null
        val id = q.text("id") ?: return null
        if (!ids.add(id)) return null
        val options = when (val raw = q["options"]) {
            null, JsonNull -> emptyList()
            is JsonArray -> raw.map {
                val option = it as? JsonObject ?: return null
                CodexInputOption(option.text("label") ?: return null, option.text("description").orEmpty())
            }
            else -> return null
        }
        CodexInputQuestion(id, q.text("header").orEmpty(), q.text("question") ?: return null,
            options, q["isOther"] == JsonPrimitive(true), q["isSecret"] == JsonPrimitive(true))
    }.takeIf { it.isNotEmpty() }
}

private fun CodexServerRequest.encode(response: CodexResponse): JsonObject = buildJsonObject {
    val decision = response.decision
    when (method) {
        CodexMethods.USER_INPUT_REQUEST -> putJsonObject("answers") {
            response.answers.forEach { (id, value) ->
                putJsonObject(id) { putJsonArray("answers") { add(value) } }
            }
        }
        CodexMethods.PERMISSIONS_APPROVAL -> {
            val accepted = decision == CodexApprovalDecision.ACCEPT || decision == CodexApprovalDecision.ACCEPT_FOR_SESSION
            put("permissions", (params["permissions"] as? JsonObject)?.takeIf { accepted } ?: JsonObject(emptyMap()))
            put("scope", if (decision == CodexApprovalDecision.ACCEPT_FOR_SESSION) "session" else "turn")
        }
        "execCommandApproval", "applyPatchApproval" -> put("decision", when (decision) {
            CodexApprovalDecision.ACCEPT -> "approved"
            CodexApprovalDecision.ACCEPT_FOR_SESSION -> "approved_for_session"
            CodexApprovalDecision.DECLINE -> "denied"
            CodexApprovalDecision.CANCEL -> "abort"
        })
        "mcpServer/elicitation/request" -> put("action", "decline")
        else -> put("decision", decision.wire)
    }
}

fun CodexServerRequest.declined(): JsonObject = encode(CodexResponse(CodexApprovalDecision.DECLINE))

suspend fun CodexApprovalManager.reply(
    sessionId: String, req: CodexServerRequest, auto: Boolean, sandboxFailed: Boolean = false
): JsonObject {
    if (!req.id.isRequestId()) return req.declined()
    val params = req.params
    val title = when (req.method) {
        CodexMethods.COMMAND_EXEC_APPROVAL, "execCommandApproval" -> "执行命令"
        CodexMethods.FILE_CHANGE_APPROVAL, "applyPatchApproval" -> "修改文件"
        CodexMethods.PERMISSIONS_APPROVAL -> "请求额外权限"
        CodexMethods.USER_INPUT_REQUEST -> "请回答以下问题"
        else -> return req.declined()
    }
    val questions = if (req.method == CodexMethods.USER_INPUT_REQUEST) {
        params.questions() ?: return req.declined()
    } else emptyList()
    if (req.method == CodexMethods.PERMISSIONS_APPROVAL && params["permissions"] !is JsonObject) return req.declined()
    val offered = params["availableDecisions"]
    val decisions = CodexApprovalDecision.entries.filterTo(mutableSetOf()) {
        offered == null || offered == JsonNull || (offered is JsonArray && JsonPrimitive(it.wire) in offered)
    }
    val manualRetry = sandboxFailed && req.method in setOf(
        CodexMethods.COMMAND_EXEC_APPROVAL, "execCommandApproval", CodexMethods.PERMISSIONS_APPROVAL
    )
    if (manualRetry) decisions.remove(CodexApprovalDecision.ACCEPT_FOR_SESSION)
    if (decisions.isEmpty()) return req.declined()
    if (auto && !manualRetry && questions.isEmpty()) {
        return if (CodexApprovalDecision.ACCEPT in decisions) req.encode(CodexResponse(CodexApprovalDecision.ACCEPT))
        else req.declined()
    }
    val detail = if (questions.isNotEmpty()) "" else params.entries.joinToString("\n") { (key, value) ->
        "$key · ${params.text(key) ?: value}"
    }
    val request = PendingCodexApproval(req.id, sessionId, req.method, title, detail, questions, decisions)
    return req.encode(awaitResponse(request))
}
