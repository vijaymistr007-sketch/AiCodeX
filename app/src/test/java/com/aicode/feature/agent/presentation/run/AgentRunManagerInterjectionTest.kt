package com.aicode.feature.agent.presentation.run

import com.aicode.feature.agent.presentation.QueueDelivery
import com.aicode.feature.agent.presentation.QueuedRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AgentRunManagerInterjectionTest {
    private fun queued(id: String, text: String = id) = QueuedRequest(
        id, text, currentFile = null, selectedCode = null, projectRoot = "project"
    )

    @Test fun editedMentionReplacesTargetAndKeepsAttachmentsWithoutReusingOldRouting() {
        val request = queued("q", "@review check").copy(modelRequest = "@review check\n\nfile.kt", teamTarget = "thread-A")
        val changed = request.edited("@tests run", "thread-B")
        assertEquals("@tests run\n\nfile.kt\n\n[群聊转达目标：thread-B]", changed.outboundText())
        val file = changed.edited("@app/src/file.kt inspect", null)
        assertEquals("@app/src/file.kt inspect\n\nfile.kt", file.outboundText())
        assertEquals(null, file.teamTarget)
        assertEquals("ordinary\n\nfile.kt", file.edited("ordinary", null).outboundText())
    }

    @Test fun startupBuffersSeparateClicksInOrderAndIgnoresDoubleTaps() {
        val inbox = Channel<QueuedRequest>(Channel.UNLIMITED)
        val other = listOf(queued("other"))
        val queues = MutableStateFlow(mapOf("chat" to listOf(queued("a"), queued("b")), "second" to other))
        for (id in listOf("b", "b", "a", "other")) requestInterjection(queues, "chat", id, inbox)
        assertEquals(listOf("b", "a"), listOf(inbox.tryReceive().getOrThrow().id, inbox.tryReceive().getOrThrow().id))
        assertEquals(true, inbox.tryReceive().isFailure)
        assertEquals(true, queues.value.getValue("chat").all { it.delivery == QueueDelivery.Inserting })
        assertEquals(other, queues.value["second"])
        inbox.close()
    }

    @Test fun commandsAndClosedTurnsMoveToFrontWithoutSteering() {
        val inbox = Channel<QueuedRequest>(Channel.UNLIMITED)
        val queues = MutableStateFlow(mapOf("chat" to listOf(queued("a"), queued("cmd", "/goal clear"))))
        assertEquals(true, requestInterjection(queues, "chat", "cmd", inbox))
        assertEquals("cmd", queues.value.getValue("chat").first().id)
        assertEquals(true, inbox.tryReceive().isFailure)
        inbox.close()
        assertEquals(true, requestInterjection(queues, "chat", "a", inbox))
        assertEquals("a", queues.value.getValue("chat").first().id)
        assertEquals(true, queues.value.getValue("chat").all { it.delivery == QueueDelivery.NextTurn })
        assertEquals(false, queued("file", "/root/workspace/readme.md").requiresNewTurn)
    }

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
