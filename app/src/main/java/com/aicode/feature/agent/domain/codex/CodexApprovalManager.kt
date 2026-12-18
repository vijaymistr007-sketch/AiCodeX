package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Codex 审批决定，对应协议里的 decision 字段。 */
enum class CodexApprovalDecision(val wire: String) {
    ACCEPT("accept"),
    ACCEPT_FOR_SESSION("acceptForSession"),
    DECLINE("decline"),
    CANCEL("cancel")
}

/** 一条等待用户决定的 Codex 审批请求。 */
data class PendingCodexApproval(
    val id: Long,
    val sessionId: String,
    /** 协议方法名：item/commandExecution/requestApproval 等。 */
    val method: String,
    val title: String,
    val detail: String
)

/**
 * Codex 审批请求的挂起队列：服务端发来 requestApproval 时挂起等待，
 * UI 回传决定后唤醒。与 [com.aicode.feature.agent.domain.tool.ToolPermissionManager] 同构。
 */
@Singleton
class CodexApprovalManager @Inject constructor() {

    private class Entry(val request: PendingCodexApproval, val decision: CompletableDeferred<CodexApprovalDecision>)

    private val pending = LinkedHashMap<Long, Entry>()
    private val lock = Any()

    private val _pendingRequests = MutableStateFlow<List<PendingCodexApproval>>(emptyList())
    val pendingRequests = _pendingRequests.asStateFlow()

    private val _pendingRequest = MutableStateFlow<PendingCodexApproval?>(null)
    val pendingRequest: StateFlow<PendingCodexApproval?> = _pendingRequest.asStateFlow()

    suspend fun awaitApproval(request: PendingCodexApproval): CodexApprovalDecision {
        val decision = CompletableDeferred<CodexApprovalDecision>()
        synchronized(lock) {
            pending[request.id] = Entry(request, decision)
            publish()
        }
        try {
            return decision.await()
        } finally {
            synchronized(lock) {
                pending.remove(request.id)
                publish()
            }
        }
    }

    fun resolve(id: Long, decision: CodexApprovalDecision) {
        val entry = synchronized(lock) { pending[id] } ?: return
        entry.decision.complete(decision)
    }

    private fun publish() {
        val requests = pending.values.map { it.request }
        _pendingRequests.value = requests
        _pendingRequest.value = requests.firstOrNull()
    }
}
