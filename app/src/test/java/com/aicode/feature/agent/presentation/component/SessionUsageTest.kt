package com.aicode.feature.agent.presentation.component

import com.aicode.feature.agent.data.local.dao.LlmCallRecordDao
import com.aicode.feature.agent.presentation.AgentAttachment
import com.aicode.feature.agent.presentation.AgentUIMessage
import com.aicode.feature.agent.presentation.BACKGROUND_NOTIFICATION_PREFIX
import com.aicode.feature.agent.presentation.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionUsageTest {
    private fun user(id: String) = AgentUIMessage(id = id, role = MessageRole.USER, content = "request")
    private fun reply(id: String) = AgentUIMessage(id = id, role = MessageRole.ASSISTANT, content = "reply")
    private fun tool(id: String, name: String = "codex.exec") =
        AgentUIMessage(id = id, role = MessageRole.TOOL, toolName = name, content = "done")

    @Test
    fun oneTurnCanHaveManyStepsAndJustOneUsageEntry() {
        val messages = listOf(
            user("u"), tool("note", "codex.commentary"), tool("a"), tool("b"),
            reply("progress").copy(content = "long message\n".repeat(380)),
            user("interjection:more"), tool("c", "codex.fileChange"),
            reply("final").copy(reasoning = "thinking")
        )
        val summary = externalActivity(messages, running = false)
        assertEquals(1, summary.turns)
        assertEquals(5, summary.steps)
        for (expanded in listOf(true, false)) {
            val items = buildChatItems(messages, mapOf("toolgroup:a" to expanded), mapOf("turn:u" to expanded))
            val reports = flattenChatProcesses(items).mapNotNull { it.turnHeader?.report }
            assertEquals(summary.steps, reports.sumOf { it.steps })
        }
        val usage = SessionUsage(summary, LlmCallRecordDao.SessionTotals(100, 15, 60, 1))
        assertEquals(1, usage.records?.calls)
        val tokens = usage.breakdown(TokenUsageSource(900, 17, 0, 0))
        assertEquals(115L, tokens.total)
        assertEquals(40L, tokens.uncached)
        assertEquals(60.0, tokens.cacheRate!!, 0.001)
    }

    @Test
    fun noticesCompactionAndPersistentRowsDoNotInflateActivity() {
        val attachment = AgentAttachment("a.txt", "~/a.txt", "/a.txt", "text/plain", 48, false)
        val messages = listOf(
            user("u"), user("marker").copy(isCompactionMarker = true),
            reply("summary").copy(isContextSummary = true),
            user("notice").copy(content = BACKGROUND_NOTIFICATION_PREFIX, isBackgroundNotification = true),
            tool("failed").copy(isCompactionFailure = true),
            tool("file").copy(attachments = listOf(attachment)),
            tool("member_turn", "codex.agents"), tool("exchange", "codex.team.exchange"),
            reply("thought").copy(content = "", reasoning = "thinking"), reply("a")
        )
        val summary = externalActivity(messages, running = false)
        assertEquals(1, summary.turns)
        assertEquals(0, summary.steps)
        val rendered = flattenChatProcesses(buildChatItems(messages, emptyMap()))
        assertEquals(0, rendered.count { it.turnHeader != null })
        assertEquals(1, rendered.count { it.key == "notice" })
    }

    @Test
    fun completedTurnsAndRunningTailUseSeparateClocks() {
        val messages = listOf(
            user("1"), tool("a"), reply("first"),
            user("2"), tool("b"), tool("c"), reply("second")
        ).mapIndexed { index, message -> message.copy(timestamp = index * 1000L) }
        val running = externalActivity(messages.dropLast(1), running = true)
        assertEquals(2, running.turns)
        assertEquals(3, running.steps)
        assertEquals(2000L, running.elapsedMillis)
        val finished = externalActivity(messages, running = false)
        assertEquals(3, finished.steps)
        assertEquals(5000L, finished.elapsedMillis)
        assertNull(finished.tokensPerSecond)
        assertNull(finished.avgTtfbMillis)
    }

    @Test
    fun invisibleRepliesKeepTheirUsageWithoutAddingStepsOrMovingTheClock() {
        val messages = listOf(
            user("u").copy(timestamp = 1000),
            reply("blank").copy(content = " \u200B", timestamp = 2000, inputTokens = 10),
            reply("answer").copy(timestamp = 3000, inputTokens = 20),
            reply("thought").copy(content = "", reasoning = "thinking", timestamp = 4000, inputTokens = 5)
        )
        val summary = externalActivity(messages, running = false)
        val rendered = flattenChatProcesses(buildChatItems(messages, emptyMap()))
        assertEquals(0, summary.steps)
        assertEquals(0, rendered.count { it.turnHeader != null })
        assertEquals(2000L, summary.elapsedMillis)
        assertEquals(mapOf("answer" to 2000L), computeTaskDurations(messages, lastTurnFinished = true))
        assertEquals(35L, summary.input)
        assertEquals(35, computeTurnUsage(messages, lastTurnFinished = true).getValue("answer").inputTokens)
    }

    @Test
    fun trailingInterjectionNeedsANewAnswerToFinishTheTurn() {
        val messages = listOf(
            user("u").copy(timestamp = 1000),
            reply("progress").copy(timestamp = 2000, inputTokens = 10),
            user("interjection:more").copy(timestamp = 3000)
        )
        val interrupted = externalActivity(messages, running = false)
        assertEquals(1, interrupted.turns)
        assertEquals(1, interrupted.steps)
        assertNull(interrupted.elapsedMillis)
        assertEquals(0, computeTaskDurations(messages, lastTurnFinished = true).size)
        assertEquals(0, computeTurnUsage(messages, lastTurnFinished = true).size)
        val finished = messages + reply("answer").copy(timestamp = 6000, inputTokens = 30)
        assertEquals(5000L, externalActivity(finished, running = false).elapsedMillis)
        assertEquals(mapOf("answer" to 5000L), computeTaskDurations(finished, lastTurnFinished = true))
        assertEquals(40, computeTurnUsage(finished, lastTurnFinished = true).getValue("answer").inputTokens)
    }

    @Test
    fun partialExternalHistoryOnlyTreatsATrailingAnswerAsTheResult() {
        val partial = listOf(reply("progress"), tool("tool"))
        val withAnswer = partial + reply("answer") + reply("summary").copy(isContextSummary = true)
        for (messages in listOf(partial, withAnswer)) {
            val summary = externalActivity(messages, running = false)
            val rendered = flattenChatProcesses(buildChatItems(messages, emptyMap()))
            assertEquals(0, summary.turns)
            assertEquals(2, summary.steps)
            assertEquals(summary.steps, rendered.single { it.turnHeader != null }.turnHeader!!.report.steps)
        }
    }

    @Test
    fun contextPercentagePreservesOverrunsAndDistinguishesUnknownBudget() {
        val source = TokenUsageSource(0, 0, 53, 100)
        assertEquals(53L, source.contextPercent)
        assertEquals(150L, source.copy(contextInput = 150).contextPercent)
        assertNull(source.copy(contextBudget = 0).contextPercent)
    }

    @Test
    fun absentLogsKeepLongTotalsAndUseOnlyMeasuredGenerationTime() {
        val messages = listOf(
            user("u"),
            reply("one").copy(inputTokens = Int.MAX_VALUE, outputTokens = 40,
                cachedInputTokens = Int.MAX_VALUE, generationWindowMillis = 1000, ttfbMillis = 250),
            reply("two").copy(inputTokens = 7, outputTokens = 20, cachedInputTokens = 7,
                generationWindowMillis = 2000, ttfbMillis = 750),
            reply("three").copy(outputTokens = 500)
        )
        val summary = externalActivity(messages, running = false)
        val usage = SessionUsage(summary, LlmCallRecordDao.SessionTotals(0, 0, 0, 0))
        assertEquals(0, usage.records?.calls)
        val historical = usage.breakdown(TokenUsageSource(0, 0, 0, 0))
        assertEquals(Int.MAX_VALUE.toLong() + 7, historical.input)
        assertEquals(0L, historical.uncached)
        assertEquals(20.0, summary.tokensPerSecond!!, 0.001)
        assertEquals(500.0, summary.avgTtfbMillis!!, 0.001)
        assertEquals(100L, usage.breakdown(TokenUsageSource(100, 10, 0, 0)).cached)
    }
}
