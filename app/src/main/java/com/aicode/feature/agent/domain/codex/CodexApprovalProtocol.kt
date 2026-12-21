package com.aicode.feature.agent.domain.codex

import com.aicode.R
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

internal class CodexSandboxFailures {
    private val failedTurns = mutableSetOf<Pair<String, String>>()

    fun record(event: CodexEvent.ItemCompleted, output: String) {
        val turn = event.turnId ?: return
        if (output.contains("cannot establish app-server socket mount isolation")) {
            failedTurns.add(event.threadId to turn)
        }
    }

    fun requiresReview(request: CodexServerRequest): Boolean {
        if (failedTurns.isEmpty()) return false
        val params = request.params
        val thread = params.text("threadId") ?: return true
        val turn = params.text("turnId") ?: return true
        return (thread to turn) in failedTurns
    }
}

fun CodexServerRequest.declined(): JsonObject = encode(CodexResponse(CodexApprovalDecision.DECLINE))

suspend fun CodexApprovalManager.reply(
    sessionId: String, req: CodexServerRequest, allowedByRule: Boolean, sandboxFailed: Boolean = false,
    label: (Int) -> String
): JsonObject {
    if (!req.id.isRequestId()) return req.declined()
    val params = req.params
    val title = when (req.method) {
        CodexMethods.COMMAND_EXEC_APPROVAL, "execCommandApproval" -> R.string.cx_approval_command
        CodexMethods.FILE_CHANGE_APPROVAL, "applyPatchApproval" -> R.string.cx_approval_files
        CodexMethods.PERMISSIONS_APPROVAL -> R.string.cx_approval_permissions
        CodexMethods.USER_INPUT_REQUEST -> R.string.cx_approval_question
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
    val permissions = (params["permissions"] ?: params["additionalPermissions"]) as? JsonObject
    val network = params["networkApprovalContext"] as? JsonObject
    if (allowedByRule && !manualRetry && questions.isEmpty() && permissions == null && network == null &&
        req.method != CodexMethods.PERMISSIONS_APPROVAL) {
        return if (CodexApprovalDecision.ACCEPT in decisions) req.encode(CodexResponse(CodexApprovalDecision.ACCEPT))
        else req.declined()
    }
    val command = if (title == R.string.cx_approval_command) {
        val raw = params["command"] ?: params["cmd"]
        if (raw is JsonArray) raw.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(" ")
        else params.text("command") ?: params.text("cmd")
    } else null
    val detail = if (questions.isNotEmpty()) "" else buildList {
        val reason = params.text("reason")?.trim()?.takeIf { it.length <= 480 && it != command }
            ?.let(::codexConversationText)?.takeIf { it.isNotBlank() && !it.contains("```") }
        if (reason != null) add(reason)
        network?.text("host")?.let { add(label(R.string.cx_approval_network) + " · " + codexDisplayText(it)) }
        if (network == null && (permissions?.get("network") as? JsonObject)?.get("enabled") == JsonPrimitive(true)) {
            add(label(R.string.cx_approval_network))
        }
        if (permissions?.get("fileSystem") is JsonObject) add(label(R.string.cx_approval_file_access))
        params.text("grantRoot")?.let { add(label(R.string.cx_approval_file_access) + " · " + codexDisplayText(it)) }
        if (isEmpty()) add(label(R.string.cx_approval_no_reason))
    }.joinToString("\n")
    val request = PendingCodexApproval(req.id, sessionId, req.method, label(title), detail, questions, decisions,
        command = command?.takeIf { it.isNotBlank() }?.let(::codexDisplayText), sandboxRetry = manualRetry,
        threadId = params.text("threadId"))
    return req.encode(awaitResponse(request))
}
