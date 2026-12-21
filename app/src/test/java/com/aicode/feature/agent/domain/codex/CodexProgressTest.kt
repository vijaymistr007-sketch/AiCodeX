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

    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

    private fun CodexChildProgress.Update.member() = json(body).getValue("agents").jsonObject.getValue(threadId).jsonObject

    private fun CodexChildProgress.collect(event: CodexEvent): List<Pair<String, CodexTeamLog>> {
        observe(event, "main")
        return log(event, "main")
    }

    @Test fun parentTaskAndChildUsageAreScopedToTheMember() {
        var now = 1000L
        val progress = CodexChildProgress { now }
        val item = json("""{"type":"subAgentActivity","id":"job","kind":"started","agentThreadId":"a","agentPath":"/root/check","prompt":"inspect","model":"small"}""")
        val start = CodexEvent.ItemStarted("main", item)
        val member = progress.observe(start, "main")!!.member()
        assertEquals(JsonPrimitive("check"), member["name"])
        assertEquals(JsonPrimitive("small"), member["model"])
        assertEquals(JsonPrimitive(1000L), member["startedAt"])
        assertEquals(JsonPrimitive(0L), member["endedAt"])
        assertEquals(JsonPrimitive(0L), member["tokens"])
        assertEquals(JsonArray(emptyList()), member["files"])
        val task = progress.log(start, "main").single().second
        assertEquals(CodexTeamLog("a", "task", "", "inspect", now), task)
        assertEquals(task, Json.decodeFromString(CodexTeamLog.serializer(), Json.encodeToString(CodexTeamLog.serializer(), task)))
        assertTrue(progress.log(start, "main").isEmpty())
        assertTrue(progress.collect(CodexEvent.ItemCompleted("main", item)).isEmpty())
        val input = json("""{"type":"userMessage","id":"u","content":[{"type":"text","text":"inspect"}]}""")
        assertTrue(progress.collect(CodexEvent.ItemCompleted("a", input)).isEmpty())
        val usage = CodexEvent.TokenUsageUpdated("a", "t", CodexTokenUsage(100, 25, 40), CodexTokenUsage(10, 3, 0))
        assertEquals(JsonPrimitive(125L), progress.observe(usage, "main")!!.member()["tokens"])
        assertNull(progress.observe(usage, "main"))
        assertTrue(progress.log(usage, "main").isEmpty())
        assertNull(progress.observe(usage.copy(threadId = "main"), "main"))
        val route = CodexEvent.Progress("a", "model/rerouted", json("""{"toModel":"large"}"""))
        assertTrue(progress.collect(route).isEmpty())
        now = 1450L
        val done = progress.observe(CodexEvent.TurnCompleted("a", "t", "completed"), "main")!!.member()
        assertEquals(JsonPrimitive("large"), done["model"])
        assertEquals(JsonPrimitive(1450L), done["endedAt"])
        assertEquals(JsonPrimitive(""), done["message"])
    }

    @Test fun streamingKeysSeparateMembersAndFinalMessagesReplaceDeltas() {
        var now = 10L
        val progress = CodexChildProgress { now }
        val delta = CodexEvent.AgentMessageDelta("a", "x", "part")
        val first = progress.collect(delta).single()
        val other = progress.collect(delta.copy(threadId = "b")).single()
        assertNotEquals(first.first, other.first)
        assertTrue(progress.collect(delta.copy(delta = "ial")).isEmpty())
        now += 300
        val next = progress.collect(delta.copy(delta = "!")).single()
        assertEquals(first.first, next.first)
        assertEquals(first.second.copy(text = "partial!"), next.second)
        val item = CodexEvent.ItemCompleted("a", json("""{"type":"agentMessage","id":"x","text":"final"}"""))
        val final = progress.collect(item).single()
        assertEquals(first.first, final.first)
        assertEquals(first.second.copy(text = "final"), final.second)
        assertTrue(progress.collect(item).isEmpty())
        assertTrue(progress.collect(delta).isEmpty())
        val done = progress.observe(CodexEvent.TurnCompleted("a", "t", "completed"), "main")!!
        assertEquals(JsonPrimitive("final"), done.member()["message"])
    }

    @Test fun publicSummaryFlushesInOrderAndNeverReadsPrivateReasoning() {
        val progress = CodexChildProgress { 100L }
        val raw = json("""{"delta":"PRIVATE","text":"PRIVATE","encrypted_content":"PRIVATE"}""")
        assertNull(progress.observe(CodexEvent.Progress("a", "item/reasoning/textDelta", raw), "main"))
        assertTrue(progress.finish().isEmpty())
        val delta = CodexEvent.ReasoningDelta("a", "r", "B", 1)
        val first = progress.collect(delta).single()
        assertEquals("summary", first.second.kind)
        assertTrue(progress.collect(delta.copy(delta = "A", summaryIndex = 0)).isEmpty())
        val end = CodexEvent.TurnCompleted("a", "t", "completed")
        val member = progress.observe(end, "main")!!.member()
        assertEquals(JsonPrimitive(""), member["message"])
        assertEquals(JsonPrimitive(""), member["activity"])
        assertEquals(first.first to first.second.copy(text = "A\n\nB", turnId = "t"), progress.log(end, "main").single())
        val item = json("""{"type":"reasoning","id":"z","text":"PRIVATE","content":["PRIVATE"],"summary":[{"type":"summary_text","text":"public"},{"type":"reasoning","text":"PRIVATE"}]}""")
        val log = progress.collect(CodexEvent.ItemCompleted("b", item)).single().second
        assertEquals("public", log.text)
        val snapshot = progress.finish().single().body
        assertFalse(snapshot.contains("PRIVATE"))
        assertFalse(snapshot.contains("public"))
    }

    @Test fun toolStartAndEndReplaceOneRecordWithoutCopyingRawOutput() {
        var now = 500L
        val progress = CodexChildProgress { now }
        progress.collect(CodexEvent.AgentMessageDelta("a", "msg", "checking"))
        val start = json("""{"type":"commandExecution","id":"x","command":"git status"}""")
        val first = progress.collect(CodexEvent.ItemStarted("a", start)).single()
        assertEquals("tool", first.second.kind)
        assertEquals("commandExecution", first.second.title)
        assertTrue(first.second.text.contains("git status"))
        assertTrue(progress.collect(CodexEvent.CommandOutputDelta("a", "x", "PRIVATE")).isEmpty())
        now += 25
        val done = CodexEvent.ItemCompleted("a", json("""{"type":"commandExecution","id":"x","exitCode":1,"aggregatedOutput":"PRIVATE"}"""))
        val member = progress.observe(done, "main")!!.member()
        assertEquals(JsonPrimitive("checking"), member["message"])
        val final = progress.log(done, "main").single()
        assertEquals(first.first, final.first)
        assertEquals(500L, final.second.time)
        assertTrue(final.second.text.contains("failed"))
        assertTrue(final.second.text.contains("25 ms"))
        assertFalse(final.second.text.contains("PRIVATE"))
        now += 400
        assertTrue(progress.collect(done).isEmpty())
        assertTrue(progress.collect(CodexEvent.ItemStarted("a", start)).isEmpty())
        assertTrue(progress.collect(CodexEvent.ItemStarted("main", start)).isEmpty())
        val mcp = json("""{"type":"mcpToolCall","id":"m","server":"local","tool":"read","arguments":{"value":"PRIVATE"}}""")
        val call = progress.collect(CodexEvent.ItemStarted("a", mcp)).single().second
        assertEquals("mcp__local__read", call.title)
        assertFalse(call.text.contains("PRIVATE"))
    }

    @Test fun patchAndCompletionCollectPathsOnceWithoutDiff() {
        val progress = CodexChildProgress()
        val patch = fileChangePatchItem(json("""{"changes":[{"path":"a.kt","kind":{"move_path":"b.kt"},"diff":"PRIVATE"},{"path":"a.kt"}]}"""), "f")
        val event = CodexEvent.Progress("a", "item/fileChange/patchUpdated", patch)
        val first = progress.collect(event).single()
        val done = CodexEvent.ItemCompleted("a", patch)
        val member = progress.observe(done, "main")!!.member()
        assertEquals(Json.parseToJsonElement("""["a.kt","b.kt"]"""), member["files"])
        assertTrue(member.getValue("activity").jsonPrimitive.content.contains("fileChange"))
        assertFalse(member.toString().contains("PRIVATE"))
        val last = progress.log(done, "main").single()
        assertEquals(first.first, last.first)
        assertFalse(last.second.text.contains("PRIVATE"))
    }

    @Test fun sensitiveFieldsAreRedactedAndStreamsAreBounded() {
        val progress = CodexChildProgress { 100L }
        progress.collect(CodexEvent.TurnStarted("a", "t"))
        val task = json("""{"type":"subAgentActivity","kind":"started","agentThreadId":"a","prompt":"password=PRIVATE","model":"secret=PRIVATE","agentPath":"/token=PRIVATE"}""")
        val tool = json("""{"type":"commandExecution","id":"tool","command":"Authorization: Bearer PRIVATE"}""")
        val events = listOf(
            CodexEvent.ItemStarted("main", task), CodexEvent.ItemStarted("a", tool),
            CodexEvent.AgentMessageDelta("a", "x", "api_key=PRIVATE"),
            CodexEvent.ReasoningDelta("a", "z", "password=PRIVATE", 0),
            CodexEvent.TurnFailed("a", "t", "token=PRIVATE")
        )
        for (event in events) {
            val update = progress.observe(event, "main")
            assertFalse(update?.body.orEmpty().contains("PRIVATE"))
            val log = progress.log(event, "main").single().second
            assertFalse(log.toString().contains("PRIVATE"))
            if (event is CodexEvent.TurnFailed) assertEquals("error", log.kind)
        }
        val long = progress.collect(CodexEvent.AgentMessageDelta("b", "x", "工作 ".repeat(10000))).single()
        assertTrue(long.second.text.length <= 4096)
        assertTrue(progress.collect(CodexEvent.AgentMessageDelta("b", "x", "more")).isEmpty())
    }

    @Test fun turnItemsRecoverMissedFinalEventsAndReplayIsSilent() {
        var now = 100L
        val progress = CodexChildProgress { now }
        assertNull(progress.observe(CodexEvent.ThreadStarted("other", "unrelated"), "main"))
        progress.collect(CodexEvent.ThreadStarted("a", "main"))
        now += 100
        progress.collect(CodexEvent.TurnStarted("a", "t"))
        val delta = progress.collect(CodexEvent.AgentMessageDelta("a", "x", "draft")).single()
        val turn = json("""{"model":"small","items":[
            {"type":"reasoning","id":"r","summary":["public"],"content":["PRIVATE"]},
            {"type":"dynamicToolCall","id":"d","tool":"lookup","durationMs":25,"arguments":{"input":"PRIVATE"}},
            {"type":"agentMessage","id":"x","text":"final"}
        ]}""")
        val done = CodexEvent.TurnCompleted("a", "t", "completed", turn)
        val member = progress.observe(done, "main")!!.member()
        assertEquals(JsonPrimitive(100L), member["startedAt"])
        assertEquals(JsonPrimitive(200L), member["endedAt"])
        assertEquals(JsonPrimitive("small"), member["model"])
        assertEquals(JsonPrimitive("final"), member["message"])
        val logs = progress.log(done, "main")
        assertEquals(listOf("summary", "tool", "message"), logs.map { it.second.kind })
        assertTrue(logs[1].second.text.contains("25 ms"))
        assertEquals(delta.first, logs.last().first)
        assertFalse(logs.toString().contains("PRIVATE"))
        now += 500
        assertNull(progress.observe(done, "main"))
        assertTrue(progress.log(done, "main").isEmpty())
    }

    @Test fun parentEndFlushesThrottledTailsBeforeUnknownSnapshot() {
        val progress = CodexChildProgress { 100L }
        val first = progress.collect(CodexEvent.AgentMessageDelta("a", "x", "one")).single()
        assertTrue(progress.collect(CodexEvent.AgentMessageDelta("a", "x", " two")).isEmpty())
        val end = CodexEvent.TurnCompleted("main", "t", "completed")
        assertNull(progress.observe(end, "main"))
        assertEquals(first.first to first.second.copy(text = "one two"), progress.log(end, "main").single())
        val member = progress.finish().single().member()
        assertEquals(JsonPrimitive("unknown"), member["status"])
        assertEquals(JsonPrimitive("one two"), member["message"])
    }

    @Test fun finishDrainsThrottledMessagesAndSummariesOnceWithoutParentEnd() {
        val progress = CodexChildProgress { 100L }
        val message = CodexEvent.AgentMessageDelta("a", "x", "one", "ta")
        val summary = CodexEvent.ReasoningDelta("b", "x", "first", 0, "tb")
        val first = progress.collect(message).single()
        val second = progress.collect(summary).single()
        assertTrue(progress.collect(message.copy(delta = " two")).isEmpty())
        assertTrue(progress.collect(summary.copy(delta = " last")).isEmpty())
        val updates = progress.finish().associateBy { it.threadId }
        assertEquals(JsonPrimitive("one two"), updates.getValue("a").member()["message"])
        assertEquals(JsonPrimitive(""), updates.getValue("b").member()["message"])
        assertTrue(updates.values.all { it.member()["status"] == JsonPrimitive("unknown") })
        assertTrue(progress.finish().isEmpty())
        assertEquals(listOf(
            first.first to first.second.copy(text = "one two"),
            second.first to second.second.copy(text = "first last")
        ), progress.drainLogs())
        assertTrue(progress.drainLogs().isEmpty())
        assertTrue(progress.log(summary, "main").isEmpty())
    }

    @Test fun firstTurnBindsDispatchInPlaceAndNextTurnResetsOnlyTurnState() {
        var now = 100L
        val progress = CodexChildProgress { now }
        val task = json("""{"type":"subAgentActivity","id":"job","kind":"started","agentThreadId":"a","agentPath":"/root/check","prompt":"inspect","model":"small"}""")
        val dispatch = progress.collect(CodexEvent.ItemStarted("main", task, "parent")).single()
        assertEquals("", dispatch.second.turnId)
        now = 150L
        val start = CodexEvent.TurnStarted("a", "t1")
        val member = progress.observe(start, "main")!!.member()
        assertEquals(JsonPrimitive(100L), member["startedAt"])
        assertEquals(JsonPrimitive("inspect"), member["activity"])
        assertTrue(progress.log(start, "other").isEmpty())
        assertEquals(dispatch.first to dispatch.second.copy(turnId = "t1"), progress.log(start, "main").single())
        assertTrue(progress.collect(start).isEmpty())
        val input = json("""{"type":"userMessage","id":"input","text":"inspect"}""")
        assertTrue(progress.collect(CodexEvent.ItemCompleted("a", input, "t1")).isEmpty())
        val file = json("""{"type":"fileChange","id":"f","changes":[{"path":"old.kt"}]}""")
        progress.collect(CodexEvent.ItemCompleted("a", file, "t1"))
        val usage = CodexTokenUsage(10, 5, 0)
        progress.collect(CodexEvent.TokenUsageUpdated("a", "t1", usage, usage))
        val delta = CodexEvent.AgentMessageDelta("a", "x", "old", "t1")
        val old = progress.collect(delta).single()
        val failure = CodexEvent.TurnFailed("a", "t1", "failed once")
        assertTrue(progress.observe(failure, "main")!!.failed)
        assertEquals("t1", progress.log(failure, "main").single().second.turnId)
        assertNull(progress.observe(start, "main"))

        now = 500L
        val next = progress.observe(CodexEvent.TurnStarted("a", "t2"), "main")!!
        assertEquals("t2", next.turnId)
        assertFalse(next.failed)
        val fresh = next.member()
        assertEquals(JsonPrimitive("t2"), fresh["turnId"])
        assertEquals(JsonPrimitive("running"), fresh["status"])
        assertEquals(JsonPrimitive("check"), fresh["name"])
        assertEquals(JsonPrimitive("small"), fresh["model"])
        assertEquals(JsonPrimitive(500L), fresh["startedAt"])
        assertEquals(JsonPrimitive(0L), fresh["endedAt"])
        assertEquals(JsonPrimitive(0L), fresh["tokens"])
        assertEquals(JsonPrimitive(""), fresh["message"])
        assertEquals(JsonPrimitive(""), fresh["activity"])
        assertEquals(JsonArray(emptyList()), fresh["files"])
        assertTrue(progress.collect(delta).isEmpty())
        assertNull(progress.observe(failure, "main"))
        val current = progress.collect(delta.copy(delta = "new", turnId = "t2")).single()
        assertNotEquals(old.first, current.first)
        assertEquals("t2", current.second.turnId)
        assertEquals("new", current.second.text)
        assertEquals(JsonPrimitive("new"), progress.finish().single().member()["message"])
    }

    @Test fun turnSwitchFlushesPreviousTailUnderItsOriginalKey() {
        val progress = CodexChildProgress { 100L }
        val delta = CodexEvent.AgentMessageDelta("a", "x", "part", "t1")
        val first = progress.collect(delta).single()
        assertTrue(progress.collect(delta.copy(delta = "ial")).isEmpty())
        val start = CodexEvent.TurnStarted("a", "t2")
        assertEquals(JsonPrimitive(""), progress.observe(start, "main")!!.member()["message"])
        val retired = requireNotNull(progress.takeRetired())
        assertEquals("t1", retired.turnId)
        assertEquals(JsonPrimitive("unknown"), retired.member()["status"])
        assertEquals(JsonPrimitive("partial"), retired.member()["message"])
        assertNull(progress.takeRetired())
        assertEquals(first.first to first.second.copy(text = "partial"), progress.log(start, "main").single())
        assertTrue(progress.drainLogs().isEmpty())
    }

    @Test fun workerReportsFollowReceiver() {
        val item = Json.parseToJsonElement("""{"tool":"wait","receiverThreadIds":["a"],"agentsStates":{"a":{"status":"completed","message":"done"},"b":{"message":"unrelated"}}}""").jsonObject
        val report = Json.parseToJsonElement(agentProgress(item)).jsonObject
        assertEquals(JsonPrimitive("wait"), report["tool"])
        assertEquals(Json.parseToJsonElement("""{"a":{"status":"completed","message":"done"}}"""), report["agents"])
    }
}
