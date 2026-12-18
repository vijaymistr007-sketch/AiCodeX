package com.aicode.feature.agent.domain.session

import com.aicode.feature.agent.data.local.dao.AgentMessageDao
import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionUseCaseRecoveryTest {
    private val sessions = mockk<ChatSessionDao>()
    private val messages = mockk<AgentMessageDao>(relaxUnitFun = true)
    private val useCase = SessionUseCase(sessions, messages)

    @Test
    fun concurrentBeginsWaitForOneRecoveryBeforeInserting() = runBlocking {
        val release = CompletableDeferred<Unit>()
        coEvery { messages.recoverInterruptedRuns(any(), any(), any(), any(), any()) } coAnswers {
            release.await()
        }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { useCase.beginRunRecovery("s", "one") }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { useCase.beginRunRecovery("s", "two") }
        try {
            assertFalse(first.isCompleted)
            assertFalse(second.isCompleted)
            coVerify(exactly = 0) { messages.insert(any()) }
        } finally {
            release.complete(Unit)
        }
        first.join()
        second.join()
        coVerify(exactly = 1) { messages.recoverInterruptedRuns(any(), any(), any(), any(), any()) }
        for (run in listOf("one", "two")) {
            coVerify(exactly = 1) {
                messages.insert(match {
                    it.id == "local-run:s:$run" && it.sessionId == "s" && it.role == "ASSISTANT" &&
                        it.content.isEmpty() && it.isCompacted && it.isContextExcluded
                })
            }
        }
    }

    @Test
    fun lateFinishDeletesOnlyTheMatchingRun() = runBlocking {
        useCase.beginRunRecovery("s", "old")
        useCase.beginRunRecovery("s", "new")
        useCase.finishRunRecovery("s", "old")
        coVerify(exactly = 1) { messages.deleteMessageById(any()) }
        coVerify(exactly = 1) { messages.deleteMessageById("local-run:s:old") }
        coVerify(exactly = 0) { messages.deleteBySession(any()) }
    }

    @Test
    fun startupAndViewModelShareRecoveryForCurrentAndLegacyPendingTools() = runBlocking {
        coEvery { sessions.defaultTitleSessionIds(any()) } returns emptyList()
        useCase.recoverOnStartup()
        coVerify(exactly = 0) { sessions.defaultTitleSessionIds(any()) }
        useCase.beginRunRecovery("s", "active")
        useCase.initColdStartCleanup()
        useCase.recoverOnStartup()
        coVerify(exactly = 1) { sessions.defaultTitleSessionIds(any()) }
        coVerify(exactly = 1) { messages.recoverInterruptedRuns(any(), any(), any(), any(), any()) }
        coVerify {
            messages.recoverInterruptedRuns(
                "local-run:*", SessionUseCase.INTERRUPTED_RUN_TEXT, "[running]", "\u23F3",
                SessionUseCase.INTERRUPTED_TOOL_TEXT
            )
        }
        coVerify(exactly = 0) { messages.markPendingToolsInterrupted(any(), any(), any()) }
    }

    @Test
    fun failedRecoveryDoesNotInsertAndNextBeginRetries() = runBlocking {
        var attempts = 0
        coEvery { messages.recoverInterruptedRuns(any(), any(), any(), any(), any()) } coAnswers {
            if (++attempts == 1) error("recovery failed")
            Unit
        }
        val failure = runCatching { useCase.beginRunRecovery("s", "first") }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        coVerify(exactly = 0) { messages.insert(any()) }
        useCase.beginRunRecovery("s", "retry")
        coVerify(exactly = 2) { messages.recoverInterruptedRuns(any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) { messages.insert(match { it.id == "local-run:s:retry" }) }
    }
}
