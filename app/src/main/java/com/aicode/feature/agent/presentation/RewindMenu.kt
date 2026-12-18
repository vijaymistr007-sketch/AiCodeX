package com.aicode.feature.agent.presentation

import com.aicode.feature.agent.data.local.entity.AgentMessageEntity
import com.aicode.feature.agent.presentation.component.RewindOption

internal enum class RewindCodeState {
    NO_RECORDED_CHANGES, SNAPSHOT_UNAVAILABLE, AVAILABLE;

    fun allows(option: RewindOption) = this == AVAILABLE || option == RewindOption.RESTORE_CONVERSATION
}

internal data class RewindMenu(
    val sessionId: String,
    val messageId: String,
    val cutoff: Long,
    val messageIds: Set<String>,
    val code: RewindCodeState
)

internal fun buildRewindMenu(
    sessionId: String,
    messageId: String,
    history: List<AgentMessageEntity>,
    hasSnapshot: Boolean
): RewindMenu? {
    val target = history.find { it.id == messageId && it.sessionId == sessionId } ?: return null
    // DAO 按时间戳包含式截断，同一毫秒的其他消息不能安全分离。
    if (target.role != MessageRole.USER.name || target.isCompactionMarker || target.isContextSummary ||
        history.any { it.timestamp == target.timestamp && it.id != messageId }) return null
    val tail = history.filter { it.timestamp >= target.timestamp }
    val plain = tail.all {
        (it.role == MessageRole.USER.name || it.role == MessageRole.ASSISTANT.name) &&
            it.toolCallsJson == null && it.toolName == null && it.toolCallId == null && it.toolArgs == null &&
            !it.isCompacted && !it.isContextSummary && !it.isCompactionMarker && !it.isError && !it.isContextExcluded
    }
    val code = when {
        hasSnapshot && tail.none { it.id != messageId && it.role == MessageRole.USER.name } -> RewindCodeState.AVAILABLE
        plain -> RewindCodeState.NO_RECORDED_CHANGES
        else -> RewindCodeState.SNAPSHOT_UNAVAILABLE
    }
    return RewindMenu(sessionId, messageId, target.timestamp, tail.mapTo(mutableSetOf()) { it.id }, code)
}
