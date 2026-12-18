package com.aicode.feature.agent.domain.codex

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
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

    @Test fun mainTurnIsInvalidUntilStartResponseEvenAfterNotification() = runBlocking {
        val events = MutableSharedFlow<CodexEvent>()
        val client = client(events)
        val session = CodexSession(client, null, resumeId = "main")
        session.startTurn("one")
        assertTrue(session.ownsTurn("main", "first"))
        assertFalse(session.ownsTurn("other", "first"))
        assertFalse(session.ownsTurn("main", "other"))
        assertFalse(session.ownsTurn("main", null))
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { session.events().collect() }
        coEvery { client.request(CodexMethods.TURN_START, any()) } coAnswers {
            events.emit(CodexEvent.TurnStarted("main", "second"))
            assertEquals("second", session.activeTurnId)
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
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { session.events().collect() }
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
        assertTrue(session.isRelatedThread("receiver"))
        assertFalse(session.ownsTurn("receiver", "new"))
        events.emit(CodexEvent.TurnStarted("receiver", "received"))
        assertTrue(session.ownsTurn("receiver", "received"))
        events.emit(CodexEvent.TurnCompleted("child", "new", "completed"))
        assertFalse(session.ownsTurn("child", "new"))
        assertTrue(session.ownsTurn("main", "first"))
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

    @Test fun deepSeekDisablesEachNamespaceInThreadConfig() {
        assertEquals(Json.parseToJsonElement("""{
            "web_search":"disabled",
            "features":{"apps":false,"plugins":false,"tool_search":false}
        }"""), deepSeekConfig())
    }
}
