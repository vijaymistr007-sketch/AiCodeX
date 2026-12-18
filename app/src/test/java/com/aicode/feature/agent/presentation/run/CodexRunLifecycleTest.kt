package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.domain.codex.CodexEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class CodexRunLifecycleTest {
    @Test fun onlyOwnerUnlocksUiBeforeQueueAdvances() {
        val owner = Job()
        val jobs = ConcurrentHashMap<String, Job>().apply { put("s", owner) }
        val cancelling = MutableStateFlow(setOf("s", "other"))
        finishCodexRun(jobs, cancelling, "s", Job()) { error("stale callback") }
        assertSame(owner, jobs["s"])
        assertTrue("s" in cancelling.value)
        var calls = 0
        owner.invokeOnCompletion {
            finishCodexRun(jobs, cancelling, "s", owner) {
                assertTrue(jobs.isEmpty())
                assertEquals(setOf("other"), cancelling.value)
                calls++
            }
        }
        owner.cancel()
        finishCodexRun(jobs, cancelling, "s", owner) { calls++ }
        assertEquals(1, calls)
    }

    @Test fun disconnectWakesTurnWhileHandlerAwaitsApproval() = runTest {
        val events = MutableSharedFlow<CodexEvent>()
        val done = CompletableDeferred<CodexEvent>()
        val waiting = CompletableDeferred<Unit>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            collectCodexEvents(events, done) {
                waiting.complete(Unit)
                awaitCancellation()
            }
        }
        try {
            withTimeout(1_000) {
                events.emit(CodexEvent.Notice("wait"))
                waiting.await()
                val failure = CodexEvent.TurnFailed("", "", "EOF")
                events.emit(failure)
                assertSame(failure, done.await())
            }
        } finally {
            collector.cancelAndJoin()
        }
    }
}
