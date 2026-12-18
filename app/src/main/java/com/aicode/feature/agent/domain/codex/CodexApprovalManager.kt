package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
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
    val submitAnswers: ((Map<String, String>) -> Unit)? = null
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

    private val pending = linkedMapOf<JsonElement, Pair<PendingCodexApproval, CompletableDeferred<CodexResponse>>>()
    private val _pendingRequests = MutableStateFlow<List<PendingCodexApproval>>(emptyList())
    val pendingRequests = _pendingRequests.asStateFlow()
    private val _pendingRequest = MutableStateFlow<PendingCodexApproval?>(null)
    val pendingRequest = _pendingRequest.asStateFlow()

    suspend fun awaitApproval(request: PendingCodexApproval) = awaitResponse(request).decision

    internal suspend fun awaitResponse(request: PendingCodexApproval): CodexResponse {
        val denied = CodexResponse(CodexApprovalDecision.DECLINE)
        val result = CompletableDeferred<CodexResponse>()
        val displayed = if (request.questions.isEmpty()) request else request.copy(submitAnswers = { values ->
            val answers = values.toMap()
            if (answers.size == request.questions.size && request.questions.all { it.accepts(answers[it.id]) }) {
                result.complete(CodexResponse(CodexApprovalDecision.ACCEPT, answers))
            }
        })
        synchronized(pending) {
            if (!request.id.isRequestId() || request.id in pending) return denied
            pending[request.id] = displayed to result
            publish()
        }
        try {
            return withTimeoutOrNull(timeoutMillis) { result.await() } ?: denied
        } finally {
            result.cancel()
            synchronized(pending) {
                pending.remove(request.id)
                publish()
            }
        }
    }

    fun resolve(id: JsonElement, decision: CodexApprovalDecision) {
        val (request, result) = synchronized(pending) { pending[id] } ?: return
        if (decision !in request.decisions) return
        if (request.questions.isNotEmpty() && decision != CodexApprovalDecision.DECLINE &&
            decision != CodexApprovalDecision.CANCEL) return
        result.complete(CodexResponse(decision))
    }

    private fun publish() {
        val requests = pending.values.map { it.first }
        _pendingRequests.value = requests
        _pendingRequest.value = requests.firstOrNull()
    }
}
