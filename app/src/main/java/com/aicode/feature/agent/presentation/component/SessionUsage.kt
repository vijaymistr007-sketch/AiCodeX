package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
import com.aicode.feature.agent.data.local.dao.SessionActivityRow
import com.aicode.feature.agent.presentation.AgentUIMessage
import com.aicode.feature.agent.presentation.BACKGROUND_NOTIFICATION_PREFIX
import com.aicode.feature.agent.presentation.COMPACTION_FAILURE_TOOL_NAME
import com.aicode.feature.agent.presentation.INTERJECTION_PREFIX
import com.aicode.feature.agent.presentation.MessageRole
import com.aicode.feature.agent.presentation.hasVisibleContent

/** 输入栏只传已有的会话快照。全量统计由弹窗打开后订阅，避免每次消息写入都触发整会话查询。 */
internal data class TokenUsageSource(
    val sessionInput: Long,
    val sessionOutput: Long,
    val contextInput: Int,
    val contextBudget: Int,
    val externalMessages: List<AgentUIMessage>? = null
) {
    val contextProgress: Float
        get() = if (contextBudget > 0) contextInput.coerceAtLeast(0).toFloat() / contextBudget else 0f

    // 整数计算避免浮点截断把 53% 显示成 52%，超过预算时仅截断进度条，保留真实比例。
    val contextPercent: Long?
        get() = if (contextBudget > 0) contextInput.coerceAtLeast(0) * 100L / contextBudget else null
}

internal data class SessionActivity(
    val turns: Int,
    val steps: Int,
    val elapsedMillis: Long?,
    val avgTtfbMillis: Double?,
    val tokensPerSecond: Double?,
    val input: Long,
    val output: Long,
    val cached: Long
)

internal data class SessionUsage(
    val activity: SessionActivity,
    val records: LlmCallRecordDao.SessionTotals?
) {
    fun breakdown(source: TokenUsageSource): UsageBreakdown {
        val logs = records?.takeIf { it.calls > 0 }
        // 老会话、已清理日志的会话仍可展示会话累计量，但不能从消息数推断调用次数。
        val useSession = source.sessionInput > 0 || source.sessionOutput > 0
        val input = logs?.input ?: if (useSession) source.sessionInput else activity.input
        val output = logs?.output ?: if (useSession) source.sessionOutput else activity.output
        return UsageBreakdown(
            input.coerceAtLeast(0), output.coerceAtLeast(0),
            (logs?.cached ?: activity.cached).coerceIn(0, input.coerceAtLeast(0))
        )
    }
}

internal data class UsageBreakdown(val input: Long, val output: Long, val cached: Long) {
    val total get() = input + output
    val uncached get() = input - cached
    val cacheRate get() = if (input > 0) cached * 100.0 / input else null
}

/** 按时间正序一次遍历。与聊天折叠条一样，分组前每个工具、每条中间正文只计一次。 */
internal fun sessionActivity(rows: Sequence<SessionActivityRow>, running: Boolean): SessionActivity {
    var turns = 0
    var steps = 0
    var start: Long? = null
    var end: Long? = null
    var elapsed = 0L
    var lastAnswerIsStep = false
    var input = 0L
    var output = 0L
    var cached = 0L
    var ttfb = 0L
    var samples = 0
    var timedOutput = 0L
    var generationMillis = 0L

    fun finishTurn() {
        // 收工后最后一条正文作为结果常显。插话之前的回复仍是过程，带附件的回复本来就常显。
        if (lastAnswerIsStep) steps--
        val from = start ?: return
        val to = end ?: return
        if (to > from) elapsed += to - from
    }

    for (row in rows) {
        when (row.role) {
            MessageRole.USER.name -> {
                if (row.preview.startsWith(BACKGROUND_NOTIFICATION_PREFIX)) continue
                if (!row.id.startsWith(INTERJECTION_PREFIX)) {
                    finishTurn()
                    turns++
                    start = row.timestamp
                }
                lastAnswerIsStep = false
                end = null
            }
            MessageRole.TOOL.name -> {
                if (row.toolName == COMPACTION_FAILURE_TOOL_NAME || row.toolName == "codex.team.log") continue
                if (!isPersistentTool(row.id, row.toolName, row.hasAttachments)) steps++
                // 外部会话可能从半轮开始。缺少轮首时，聊天只将末尾的回复作为常显结果。
                if (start == null) lastAnswerIsStep = false
                end = null
            }
            MessageRole.ASSISTANT.name -> {
                input += row.inputTokens
                output += row.outputTokens
                cached += row.cachedInputTokens
                row.ttfbMillis?.takeIf { it > 0 }?.let { ttfb += it; samples++ }
                val window = row.generationWindowMillis ?: 0
                if (window > 0 && row.outputTokens > 0) {
                    timedOutput += row.outputTokens
                    generationMillis += window
                }
                if (!row.hasAttachments && !row.preview.hasVisibleContent()) continue
                lastAnswerIsStep = !row.hasAttachments
                if (lastAnswerIsStep) steps++
                end = row.timestamp
            }
        }
    }
    if (!running) finishTurn()
    return SessionActivity(
        turns, steps, elapsed.takeIf { it > 0 },
        if (samples > 0) ttfb.toDouble() / samples else null,
        if (generationMillis > 0) timedOutput * 1000.0 / generationMillis else null,
        input, output, cached
    )
}

/** 外部会话由插件分页提供，不能用它的 ID 查询本地同名会话。 */
internal fun externalActivity(messages: List<AgentUIMessage>, running: Boolean): SessionActivity =
    sessionActivity(messages.asSequence().filterNot { it.isSystemCardInTurn() }.map {
        SessionActivityRow(
            id = it.id, role = it.role.name, timestamp = it.timestamp, toolName = it.toolName,
            preview = it.content, hasAttachments = it.attachments.isNotEmpty(),
            inputTokens = it.inputTokens, cachedInputTokens = it.cachedInputTokens,
            outputTokens = it.outputTokens, ttfbMillis = it.ttfbMillis,
            generationWindowMillis = it.generationWindowMillis
        )
    }, running)
