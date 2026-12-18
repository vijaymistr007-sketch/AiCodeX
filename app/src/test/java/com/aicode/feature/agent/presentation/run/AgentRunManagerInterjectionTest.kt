package com.aicode.feature.agent.presentation.run

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AgentRunManagerInterjectionTest {
    @Test
    fun persistenceFailureAfterAckLeavesOnlyNextRequest() = runTest {
        val queue = mutableListOf("current", "next")
        val sent = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        deliverQueuedInterjection(
            steer = { sent += queue.first() },
            dequeue = { queue.removeAt(0) },
            persist = {
                assertEquals(listOf("next"), queue)
                error("write failed")
            },
            warn = { warnings += it }
        )
        assertEquals(listOf("current"), sent)
        assertEquals(listOf("next"), queue)
        assertEquals(listOf("Codex 插话已确认，本地历史更新失败，不重发"), warnings)
    }

    @Test
    fun missingAckKeepsRequestAndSkipsPersistence() = runTest {
        val warnings = mutableListOf<String>()
        deliverQueuedInterjection(
            steer = { error("missing ack") },
            dequeue = { throw AssertionError("unexpected dequeue") },
            persist = { throw AssertionError("unexpected persistence") },
            warn = { warnings += it }
        )
        assertEquals(listOf("Codex 插话未确认，检查队列"), warnings)
    }

    @Test
    fun cancellationAfterAckPropagatesAfterDequeue() = runTest {
        val cancellation = CancellationException("cancelled")
        var dequeued = false
        val failure = runCatching {
            deliverQueuedInterjection(
                steer = {},
                dequeue = { dequeued = true },
                persist = { throw cancellation },
                warn = { throw AssertionError(it) }
            )
        }.exceptionOrNull()
        assertSame(cancellation, failure)
        assertEquals(true, dequeued)
    }
}
