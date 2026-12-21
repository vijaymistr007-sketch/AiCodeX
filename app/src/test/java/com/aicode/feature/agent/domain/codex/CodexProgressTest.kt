package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CodexProgressTest {
    @Test fun hookRunKeepsIdAndReportsFailure() {
        val start = Json.parseToJsonElement("""{"run":{"id":"a","eventName":"stop","status":"running","durationMs":null}}""").jsonObject
        val end = Json.parseToJsonElement("""{"run":{"id":"a","eventName":"stop","status":"failed","durationMs":8,"statusMessage":"检查失败","entries":[{"kind":"error","text":"格式错误"}]}}""").jsonObject
        assertEquals("a" to "Hook · stop · 运行中", hookProgress(start))
        assertEquals("a" to "Hook · stop · 失败 · 8 ms\n检查失败\n[error] 格式错误", hookProgress(end))
        assertNull(hookProgress(buildJsonObject { putJsonObject("run") {} }))
    }

    @Test fun reviewScopes() {
        assertEquals(JsonPrimitive("uncommittedChanges"), reviewTarget("")["type"])
        assertEquals(JsonPrimitive("main"), reviewTarget("branch main")["branch"])
        assertEquals(JsonPrimitive("987abcd"), reviewTarget("commit 987abcd")["sha"])
        assertEquals(JsonPrimitive("check changes"), reviewTarget("check changes")["instructions"])
        assertTrue(runCatching { reviewTarget("commit") }.isFailure)
    }

    @Test fun planKeepsOrderAndStatus() {
        val input = Json.parseToJsonElement("""{"plan":[{"step":"read","status":"completed"},{"step":"run","status":"inProgress"}]}""").jsonObject
        val snapshot = Json.parseToJsonElement(codexPlan(input)!!).jsonObject
        assertEquals(JsonPrimitive(1), snapshot["completed"])
        assertEquals(JsonPrimitive("in_progress"), snapshot.getValue("items").jsonArray[1].jsonObject["status"])
        assertNull(codexPlan(buildJsonObject {}))
    }

    @Test fun fileChangePatchUsesExistingItemDisplayShape() {
        val params = Json.parseToJsonElement("""{"threadId":"t","turnId":"u","itemId":"i","changes":[{"path":"a.kt","kind":{"type":"update","move_path":null},"diff":"@@"}]}""").jsonObject
        val item = fileChangePatchItem(params, "i")
        assertEquals(JsonPrimitive("fileChange"), item["type"])
        assertEquals(JsonPrimitive("i"), item["id"])
        assertEquals(params["changes"], item["changes"])
    }

    private fun activity(kind: String) = Json.parseToJsonElement(
        """{"type":"subAgentActivity","kind":"$kind","agentThreadId":"child","agentPath":"/root/git_inspection"}"""
    ).jsonObject

    @Test fun v2ActivityAndTurnShareOneThreadAndFailureSurvivesCompletionNotice() {
        val progress = CodexChildProgress()
        fun event(ev: CodexEvent) = progress.observe(ev, "main")
        assertNull(event(CodexEvent.TurnStarted("main", "t")))
        val start = event(CodexEvent.ItemStarted("main", activity("started"), "t"))!!
        assertEquals("child", start.threadId)
        assertTrue(start.body.contains("git_inspection"))
        assertNull(event(CodexEvent.ItemCompleted("main", activity("started"), "t")))
        val failed = event(CodexEvent.TurnFailed("child", "c", "upstream rejected"))!!
        assertTrue(failed.failed)
        assertTrue(failed.body.contains("upstream rejected"))
        assertNull(event(CodexEvent.ItemCompleted("main", activity("completed"), "t")))
        assertFalse(event(CodexEvent.TurnStarted("child", "next"))!!.failed)
    }

    @Test fun unresolvedThreadDoesNotStayRunningOrClaimSuccess() {
        val progress = CodexChildProgress()
        progress.observe(CodexEvent.ItemStarted("main", activity("started"), "t"), "main")
        val last = progress.finish().single()
        assertEquals(JsonPrimitive("unknown"), Json.parseToJsonElement(last.body).jsonObject["status"])
        assertTrue(progress.finish().isEmpty())
        val rejected = "media URLs are not allowed in encrypted_content"
        assertEquals(rejected, childErrorText("payload: $rejected, private details"))
    }

    @Test fun childFinalTextReplacesPartialDeltasAndSurvivesTurnCompletion() {
        val progress = CodexChildProgress()
        progress.observe(CodexEvent.AgentMessageDelta("child", "a", "part"), "main")
        for (id in listOf("a", "b")) {
            val message = Json.parseToJsonElement("""{"type":"agentMessage","id":"$id","text":"final $id"}""").jsonObject
            progress.observe(CodexEvent.ItemCompleted("child", message), "main")
        }
        val done = progress.observe(CodexEvent.TurnCompleted("child", "c", "completed"), "main")!!
        val body = Json.parseToJsonElement(done.body).jsonObject
        val child = body.getValue("agents").jsonObject.getValue("child").jsonObject
        assertEquals(JsonPrimitive("final a\nfinal b"), child["message"])
        assertEquals(JsonPrimitive("completed"), child["status"])
    }

    @Test fun workerReportsFollowReceiver() {
        val item = Json.parseToJsonElement("""{"tool":"wait","receiverThreadIds":["a"],"agentsStates":{"a":{"status":"completed","message":"done"},"b":{"message":"unrelated"}}}""").jsonObject
        val report = Json.parseToJsonElement(agentProgress(item)).jsonObject
        assertEquals(JsonPrimitive("wait"), report["tool"])
        assertEquals(Json.parseToJsonElement("""{"a":{"status":"completed","message":"done"}}"""), report["agents"])
    }
}
