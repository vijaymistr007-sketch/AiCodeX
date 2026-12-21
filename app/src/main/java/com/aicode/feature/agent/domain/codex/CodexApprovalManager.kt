package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

enum class CodexApprovalDecision(val wire: String) {
    ACCEPT("accept"), ACCEPT_FOR_SESSION("acceptForSession"), DECLINE("decline"), CANCEL("cancel")
}

data class CodexInputOption(val label: String, val description: String)

data class CodexInputQuestion(
    val id: String,
    val header: String,
    val question: String,
    val options: List<CodexInputOption>,
    val isOther: Boolean,
    val isSecret: Boolean
) {
    fun accepts(value: String?) = !value.isNullOrBlank() &&
        (options.isEmpty() || isOther || options.any { it.label == value })
}

data class PendingCodexApproval(
    val id: JsonElement,
    val sessionId: String,
    val method: String,
    val title: String,
    val detail: String,
    val questions: List<CodexInputQuestion> = emptyList(),
    val decisions: Set<CodexApprovalDecision> = CodexApprovalDecision.entries.toSet(),
    val submitAnswers: ((Map<String, String>) -> Unit)? = null,
    val command: String? = null,
    val sandboxRetry: Boolean = false,
    val threadId: String? = null
)

internal data class CodexResponse(
    val decision: CodexApprovalDecision,
    val answers: Map<String, String> = emptyMap()
)

internal fun JsonElement.isRequestId() = this is JsonPrimitive && this !== JsonNull &&
    (isString || longOrNull != null)

@Singleton
class CodexApprovalManager internal constructor(private val timeoutMillis: Long) {
    @Inject constructor() : this(110_000L)

    private class Entry(
        val displayed: PendingCodexApproval,
        val rpcId: JsonElement,
        val result: CompletableDeferred<CodexResponse>
    )

    private val pending = linkedMapOf<JsonElement, Entry>()
    private val _pendingRequests = MutableStateFlow<List<PendingCodexApproval>>(emptyList())
    val pendingRequests = _pendingRequests.asStateFlow()
    private val _pendingRequest = MutableStateFlow<PendingCodexApproval?>(null)
    val pendingRequest = _pendingRequest.asStateFlow()

    suspend fun awaitApproval(request: PendingCodexApproval) = awaitResponse(request).decision

    internal suspend fun awaitResponse(request: PendingCodexApproval): CodexResponse {
        val denied = CodexResponse(CodexApprovalDecision.DECLINE)
        val result = CompletableDeferred<CodexResponse>()
        // RPC IDs can recur across sessions and after a previous prompt expires.
        val id = JsonPrimitive(UUID.randomUUID().toString())
        val displayed = request.copy(id = id, submitAnswers = if (request.questions.isEmpty()) null else { values ->
            val answers = values.toMap()
            if (answers.size == request.questions.size && request.questions.all { it.accepts(answers[it.id]) }) {
                finish(id, CodexResponse(CodexApprovalDecision.ACCEPT, answers))
            }
        })
        synchronized(pending) {
            if (!request.id.isRequestId()) return denied
            if (pending.values.any { it.displayed.sessionId == request.sessionId && it.rpcId == request.id }) return denied
            pending[id] = Entry(displayed, request.id, result)
            publish()
        }
        try {
            return withTimeoutOrNull(timeoutMillis) { result.await() } ?: denied
        } finally {
            synchronized(pending) {
                if (pending.remove(id) != null) publish()
            }
            result.cancel()
        }
    }

    fun resolve(id: JsonElement, decision: CodexApprovalDecision) {
        val request = synchronized(pending) { pending[id]?.displayed } ?: return
        if (decision !in request.decisions) return
        if (request.questions.isNotEmpty() && decision != CodexApprovalDecision.DECLINE &&
            decision != CodexApprovalDecision.CANCEL) return
        finish(id, CodexResponse(decision))
    }

    private fun finish(id: JsonElement, response: CodexResponse) {
        val entry = synchronized(pending) {
            val current = pending.remove(id) ?: return
            publish()
            current
        }
        entry.result.complete(response)
    }

    private fun publish() {
        val requests = pending.values.map { it.displayed }
        _pendingRequests.value = requests
        _pendingRequest.value = requests.firstOrNull()
    }
}
