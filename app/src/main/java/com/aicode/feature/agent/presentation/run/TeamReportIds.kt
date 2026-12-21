package com.aicode.feature.agent.presentation.run

internal class TeamReportIds(private val parentMessageId: String) {
    private val firstTurns = mutableMapOf<String, String>()

    fun id(threadId: String, turnId: String): String {
        // 派发事件先于子回合 ID，首次绑定须更新同一张卡片。
        val first = turnId.isEmpty() || firstTurns.getOrPut(threadId) { turnId } == turnId
        val suffix = if (first) "" else "_${turnId.length}_$turnId"
        return "${parentMessageId}_child_${threadId.length}_${threadId}${suffix}_turn"
    }
}
