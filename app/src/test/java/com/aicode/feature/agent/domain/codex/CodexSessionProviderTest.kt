package com.aicode.feature.agent.domain.codex

import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.serialization.json.JsonObject
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexSessionProviderTest {
    private fun client(source: MutableSharedFlow<CodexEvent>) = mockk<CodexAppServerClient> {
        every { events } returns source
        coEvery { initialize() } returns Unit
        coEvery { request(CodexMethods.THREAD_RESUME, any()) } returns
            Json.parseToJsonElement("""{"thread":{"id":"main"}}""").jsonObject
        coEvery { request(CodexMethods.TURN_START, any()) } returns
            Json.parseToJsonElement("""{"turn":{"id":"first"}}""").jsonObject
    }

    @Test fun approvalReviewerAppliesToNewAndResumedThreadsAndTurns() = runBlocking {
        for (resume in listOf(null, "main")) for (auto in listOf(false, true)) {
            val client = client(MutableSharedFlow())
            every { client.dynamicTools } returns CodexDynamicTools(emptyList())
            coEvery { client.request(CodexMethods.THREAD_START, any()) } returns
                Json.parseToJsonElement("""{"thread":{"id":"main"}}""").jsonObject
            CodexSession(client, null, resumeId = resume, autoReview = auto).startTurn("one")
            val expected = JsonPrimitive(if (auto) "auto_review" else "user")
            val method = if (resume == null) CodexMethods.THREAD_START else CodexMethods.THREAD_RESUME
            for (rpc in listOf(method, CodexMethods.TURN_START)) {
                coVerify { client.request(rpc, match<JsonObject> {
                    it["approvalsReviewer"] == expected && it["approvalPolicy"] == JsonPrimitive("on-request")
                }) }
            }
        }
    }

    @Test fun recoveryReadsOnlyTheRequestedTurnAndRetiresItsChildren() = runBlocking {
        val events = MutableSharedFlow<CodexEvent>()
        val client = client(events)
        every { client.disconnected } returns kotlinx.coroutines.CompletableDeferred<String>()
        coEvery { client.request("thread/turns/list", any(), false) } returns
            Json.parseToJsonElement("""{"data":[{"id":"first","status":"completed","items":[]}]}""").jsonObject
        val session = CodexSession(client, null, resumeId = "main")
        session.startTurn("one")
        val collector = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { session.events().collect() }
        events.emit(CodexEvent.ThreadStarted("child", "main"))
        events.emit(CodexEvent.TurnStarted("child", "work"))
        assertNull(session.latestTurn("old"))
        session.retireTurn("old")
        assertTrue(session.ownsTurn("child", "work"))
        assertEquals(JsonPrimitive("completed"), session.latestTurn("first")?.get("status"))
        session.retireTurn("first")
        assertNull(session.activeTurnId)
        assertFalse(session.ownsTurn("child", "work"))
        collector.cancelAndJoin()
    }

    @Test fun mainTurnIsInvalidUntilStartResponseEvenAfterNotification() = runBlocking {
        val events = MutableSharedFlow<CodexEvent>()
        val client = client(events)
        val session = CodexSession(client, null, resumeId = "main")
        session.startTurn("one")
        assertTrue(session.ownsTurn("main", "first"))
        assertFalse(session.ownsTurn("other", "first"))
        assertFalse(session.ownsTurn("main", "other"))
        assertFalse(session.ownsTurn("main", null))
        val collector = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { session.events().collect() }
        coEvery { client.request(CodexMethods.TURN_START, any()) } coAnswers {
            events.emit(CodexEvent.TurnStarted("main", "second"))
            assertNull(session.activeTurnId)
            assertFalse(session.ownsTurn("main", "first"))
            assertFalse(session.ownsTurn("main", "second"))
            Json.parseToJsonElement("""{"turn":{"id":"second"}}""").jsonObject
        }
        session.startTurn("two")
        assertTrue(session.ownsTurn("main", "second"))
        assertFalse(session.ownsTurn("main", "first"))
        collector.cancelAndJoin()
    }

    @Test fun parentAndReceiverThreadsOwnOnlyTheirCurrentTurn() = runBlocking {
        val events = MutableSharedFlow<CodexEvent>()
        val session = CodexSession(client(events), null, resumeId = "main")
        session.startTurn("one")
        val collector = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { session.events().collect() }
        events.emit(CodexEvent.ThreadStarted("foreign", "other"))
        events.emit(CodexEvent.TurnStarted("foreign", "first"))
        assertFalse(session.ownsTurn("foreign", "first"))
        events.emit(CodexEvent.ThreadStarted("child", "main"))
        events.emit(CodexEvent.TurnStarted("child", "old"))
        assertTrue(session.ownsTurn("child", "old"))
        events.emit(CodexEvent.TurnStarted("child", "new"))
        assertFalse(session.ownsTurn("child", "old"))
        events.emit(CodexEvent.TurnCompleted("child", "old", "completed"))
        assertTrue(session.ownsTurn("child", "new"))
        val item = Json.parseToJsonElement("""{"receiverThreadIds":["receiver"]}""").jsonObject
        events.emit(CodexEvent.ItemStarted("main", item, "first"))
        assertFalse(session.isRelatedThread("receiver"))
        val spawn = Json.parseToJsonElement("""{"type":"collabAgentToolCall","tool":"spawnAgent",
            "status":"completed","senderThreadId":"main","receiverThreadIds":["receiver"],"agentsStates":{"other":{}}}""").jsonObject
        events.emit(CodexEvent.ItemCompleted("main", spawn, "old"))
        assertFalse(session.isRelatedThread("receiver"))
        events.emit(CodexEvent.ItemCompleted("main", spawn, "first"))
        assertFalse(session.isRelatedThread("other"))
        assertTrue(session.isRelatedThread("receiver"))
        assertFalse(session.ownsTurn("receiver", "new"))
        events.emit(CodexEvent.TurnStarted("receiver", "received"))
        assertTrue(session.ownsTurn("receiver", "received"))
        events.emit(CodexEvent.TurnCompleted("child", "new", "completed"))
        assertFalse(session.ownsTurn("child", "new"))
        assertTrue(session.ownsTurn("main", "first"))
        collector.cancelAndJoin()
    }

    @Test fun v2ChildWithoutThreadStartedReceivesOnlyItsOwnToolsAndApprovals() = runBlocking {
        val events = MutableSharedFlow<CodexEvent>()
        val session = CodexSession(client(events), null, resumeId = "main")
        val seen = mutableListOf<CodexEvent>()
        session.startTurn("inspect")
        val collector = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            session.events().collect { seen.add(it) }
        }
        fun activity(id: String, kind: String) = Json.parseToJsonElement(
            """{"type":"subAgentActivity","kind":"$kind","agentThreadId":"$id","agentPath":"/root/inspect"}"""
        ).jsonObject
        events.emit(CodexEvent.ItemStarted("main", activity("stale", "started"), "old"))
        events.emit(CodexEvent.ItemCompleted("main", activity("done", "completed"), "first"))
        assertFalse(session.isRelatedThread("stale"))
        assertFalse(session.isRelatedThread("done"))
        events.emit(CodexEvent.TurnStarted("early", "before"))
        assertFalse(session.ownsTurn("early", "before"))
        events.emit(CodexEvent.ItemCompleted("main", activity("early", "started"), "first"))
        assertTrue(session.ownsTurn("early", "before"))
        events.emit(CodexEvent.TurnStarted("late", "gone"))
        events.emit(CodexEvent.TurnCompleted("late", "gone", "completed"))
        events.emit(CodexEvent.ItemCompleted("main", activity("late", "started"), "first"))
        assertFalse(session.ownsTurn("late", "gone"))
        events.emit(CodexEvent.ItemStarted("main", activity("child", "started"), "first"))
        events.emit(CodexEvent.TurnStarted("child", "inspect"))
        val read = CodexEvent.WorkspaceRead("child", "r", ".", "inspect")
        val approval = CodexEvent.ApprovalRequested(CodexServerRequest(JsonPrimitive(2),
            CodexMethods.COMMAND_EXEC_APPROVAL, Json.parseToJsonElement("""{"threadId":"child","turnId":"inspect"}""").jsonObject))
        events.emit(read)
        events.emit(approval)
        assertEquals(listOf(read, approval), seen.takeLast(2))
        events.emit(CodexEvent.TurnCompleted("child", "inspect", "completed"))
        assertFalse(session.ownsTurn("child", "inspect"))
        collector.cancelAndJoin()
    }

    @Test fun earlyEventsAreRoutedInOrderAndStaleRequestsDeclined() = runBlocking {
        val events = MutableSharedFlow<CodexEvent>()
        val client = client(events)
        val session = CodexSession(client, null, resumeId = "main")
        val seen = mutableListOf<CodexEvent>()
        val collector = launch(Dispatchers.Unconfined) { session.events().collect { seen.add(it) } }
        val params = Json.parseToJsonElement("""{"threadId":"main","turnId":"old"}""").jsonObject
        val req = CodexServerRequest(JsonPrimitive(1), CodexMethods.COMMAND_EXEC_APPROVAL, params)
        every { client.respondToServerRequest(any(), any()) } returns Unit
        every { client.respondTool(any(), any()) } returns Unit
        val text = CodexEvent.AgentMessageDelta("main", "item", "early", "first")
        val end = CodexEvent.TurnCompleted("main", "first", "completed")
        val error = CodexEvent.Progress("main", CodexMethods.ERROR, Json.parseToJsonElement("{}").jsonObject)
        coEvery { client.request(CodexMethods.TURN_START, any()) } coAnswers {
            events.emit(CodexEvent.TurnStarted("main", "old"))
            events.emit(CodexEvent.ApprovalRequested(req))
            events.emit(CodexEvent.BrowserCall("foreign", "b", params, "first"))
            events.emit(CodexEvent.PluginCall("main", "p", "plugin", params, null))
            events.emit(CodexEvent.McpCall("main", "old", "m", "server", null, "tool", params))
            events.emit(text.copy(turnId = "old"))
            events.emit(text)
            events.emit(error)
            events.emit(end)
            assertTrue(seen.isEmpty())
            Json.parseToJsonElement("""{"turn":{"id":"first"}}""").jsonObject
        }
        session.startTurn("one")
        events.emit(text)
        assertEquals(listOf(text, error, end), seen)
        assertNull(session.activeTurnId)
        verify(exactly = 1) { client.respondToServerRequest(req.id, req.declined()) }
        for (id in listOf("b", "p", "m")) verify(exactly = 1) {
            client.respondTool(id, match { it["success"] == JsonPrimitive(false) })
        }
        collector.cancelAndJoin()
    }

    @Test fun childTextAndLateTurnsStayOutOfMainText() = runBlocking {
        val events = MutableSharedFlow<CodexEvent>()
        val session = CodexSession(client(events), null, resumeId = "main")
        val text = mutableListOf<String>()
        session.startTurn("one")
        val collector = launch(Dispatchers.Unconfined) { session.agentTextDeltas().collect { text.add(it) } }
        events.emit(CodexEvent.ThreadStarted("child", "main"))
        events.emit(CodexEvent.TurnStarted("child", "c"))
        events.emit(CodexEvent.AgentMessageDelta("child", "i", "child", "c"))
        events.emit(CodexEvent.AgentMessageDelta("main", "i", "main", "first"))
        events.emit(CodexEvent.TurnFailed("main", "first", "failed"))
        events.emit(CodexEvent.TurnStarted("child", "c"))
        assertFalse(session.isRelatedThread("child"))
        assertEquals(listOf("main"), text)
        collector.cancelAndJoin()
    }

    @Test fun selectionIsLocalAndDeletedProviderNeverFallsBack() = runBlocking {
        var bytes: ByteArray? = null
        val store = CodexProviderStore({ bytes }, { bytes = it })
        val url = "https://api.openai.com/v1"
        store.save(null, "A", url, "deepseek-v4", "first", headers = mapOf("X-Test" to "only-a"))
        val id = store.providers.value.single().id
        store.save(null, "B", url, "other", "second")
        val global = store.launchConfig()!!
        assertNull(store.launchConfig(true to null))
        val custom = store.launchConfig(true to id)!!
        assertEquals(setOf("first", "only-a"), custom.env.values.toSet())
        assertEquals(listOf("second"), store.launchConfig(false to id)!!.env.values.toList())
        store.save(id, "A", url, "deepseek-v4", "replacement")
        val updated = store.launchConfig(true to id)!!
        assertTrue(custom.revision != updated.revision)
        assertEquals("replacement", updated.env["AICODE_CODEX_API_KEY"])
        store.select(store.providers.value.single { it.id != id }.id)
        store.delete(id)
        val error = runCatching { store.launchConfig(true to id) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertEquals(global.revision, store.launchConfig()!!.revision)
    }

    @Test fun deepSeekOverridesOnlyLeavesAndPreservesNativeConcurrency() {
        val config = deepSeekConfig()
        assertEquals(Json.parseToJsonElement("""{
            "web_search":"disabled", "agents.enabled":true,
            "features.apps":false, "features.plugins":false, "features.tool_search":false,
            "features.multi_agent_v2.enabled":true
        }"""), config)
        assertFalse(config.keys.any { CODEX_THREAD_LIMIT == it || CODEX_THREAD_LIMIT.startsWith("$it.") })
    }

    @Test fun nativeSubagentConfigMapsChildLimitToV2SessionSlots() {
        assertEquals(
            listOf(
                "-c", "agents.enabled=true",
                "-c", "features.multi_agent_v2.enabled=true",
                "-c", "features.multi_agent_v2.disable_native_tools=false",
                "-c", "features.multi_agent_v2.max_concurrent_threads_per_session=21"
            ),
            nativeSubagentConfigArgs(20)
        )
        assertEquals(
            "features.multi_agent_v2.max_concurrent_threads_per_session=2",
            nativeSubagentConfigArgs(1).last()
        )
    }
}
