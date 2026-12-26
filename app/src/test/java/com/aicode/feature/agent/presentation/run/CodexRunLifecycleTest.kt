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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class CodexRunLifecycleTest {
    @Test fun progressIsConsumedOnceAndNeverTakesTheAnswer() {
        val reply = CodexTurnReply()
        reply.message("first", Json.parseToJsonElement("""{"phase":"commentary","text":"准备检查"}""").jsonObject)
        assertEquals("准备检查", reply.takeProgress())
        assertNull(reply.takeProgress(beforeTool = true))
        reply.append("second", "正在检查")
        assertNull(reply.takeProgress())
        assertEquals("正在检查", reply.takeProgress(beforeTool = true))
        reply.toolStarted()
        assertNull(reply.result())
        reply.message("end", Json.parseToJsonElement("""{"phase":"final_answer","text":"结果"}""").jsonObject)
        assertNull(reply.takeProgress(beforeTool = true))
        assertEquals("结果", reply.result())
    }

    @Test fun completionReplacesPartialDeltasWithoutRepeatingProgress() {
        val reply = CodexTurnReply()
        reply.append("p", "正在写入")
        reply.toolStarted()
        assertNull(reply.result())
        reply.append("a", "完成")
        reply.message("a", Json.parseToJsonElement("""{"phase":"final_answer","text":"完成 [页面](~/workspace/index.html)"}""").jsonObject)
        assertEquals("完成 [页面](~/workspace/index.html)", reply.result())
        reply.message("b", Json.parseToJsonElement("""{"phase":"commentary","text":"检查中"}""").jsonObject)
        assertNull(reply.result())
        reply.message("c", Json.parseToJsonElement("""{"phase":"partial_answer","text":"半段"}""").jsonObject)
        assertNull(reply.result())
        reply.append("d", "\u200b\u3164")
        assertNull(reply.result())
    }

    @Test fun historyRequiresExactCompletedTurnAndAnAnswerAfterToolUse() {
        val page = """{"status":"completed","id":"t1","items":[{"type":"agentMessage","text":"will write"},{"type":"fileChange"},{"type":"agentMessage","text":"saved"}]}"""
        fun read(text: String) = completedTurnReply(Json.parseToJsonElement(text).jsonObject, "t1")
        assertEquals("saved", read(page))
        assertNull(read(page.replace("t1", "t2")))
        assertNull(read(page.replace("completed", "failed")))
        assertNull(read(page.replace("saved", "")))
        assertNull(read(page.replace("\"text\":\"saved\"", "\"phase\":\"commentary\",\"text\":\"wait\"")))
        assertNull(read(page.replace(",{" + "\"type\":\"agentMessage\",\"text\":\"saved\"}", "")))
    }

    @Test fun interjectionsSplitLiveTextAndHistoryOnlyWithinTheSameItem() {
        val reply = CodexTurnReply()
        reply.append("a", "first")
        reply.markInterjection()
        assertNull(reply.result())
        reply.append("a", " second")
        assertEquals(" second", reply.toString())
        reply.markInterjection()
        reply.message("a", Json.parseToJsonElement("""{"text":"first second third"}""").jsonObject)
        assertEquals("third", reply.result())
        val page = """{"status":"completed","id":"t","items":[{"id":"a","type":"agentMessage","text":"first second third"}]}"""
        assertEquals("third", completedTurnReply(Json.parseToJsonElement(page).jsonObject, "t", reply))
        reply.append("b", "first second third")
        assertEquals("first second third", reply.result())
    }

    @Test fun longStreamRefreshIsBoundedAndFinalTextIsComplete() {
        val tick = CodexStreamRefresh()
        val reply = CodexTurnReply()
        var count = 0
        repeat(10_000) { n ->
            reply.append("a", "abcdefghij")
            if (tick.ready(n.toLong(), reply.length)) count++
        }
        assertTrue(count in 90..105)
        assertTrue(tick.ready(10_000L, reply.length, force = true))
        assertEquals("abcdefghij".repeat(10_000), reply.result())
    }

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
