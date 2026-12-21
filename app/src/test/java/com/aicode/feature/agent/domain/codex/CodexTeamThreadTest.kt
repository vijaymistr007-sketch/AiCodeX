package com.aicode.feature.agent.domain.codex

import com.aicode.feature.agent.domain.container.ContainerProfile
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import io.mockk.Runs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CodexTeamThreadTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Before fun setUp() {
        mockkConstructor(CodexAppServerClient::class)
        every { anyConstructed<CodexAppServerClient>().close() } just Runs
        every { anyConstructed<CodexAppServerClient>().disconnected } returns
            CompletableDeferred<String>().apply { complete("stopped") }
        coEvery { anyConstructed<CodexAppServerClient>().initialize() } returns Unit
    }

    @After fun tearDown() {
        unmockkConstructor(CodexAppServerClient::class)
    }

    @Test fun readResponseExposesPublicHistoryAndRedactsSecrets() {
        val result = response(
            thread("child", "protocol-session", "main", "active", true, "turn-2", """
                [{"type":"userMessage","id":"u","content":[{"type":"text","text":"检查"}]},
                 {"type":"reasoning","id":"r","summary":["先检查 Bearer secret-value"],"content":["private chain"]},
                 {"type":"commandExecution","id":"c","command":"cat config --api-key=sk-secret","aggregatedOutput":"token: sk-output"},
                 {"type":"agentMessage","id":"a","text":"完成，Authorization: Bearer sk-live"}]
            """)
        )

        val thread = CodexTeamThread.fromReadResponse(result, "protocol-session", "child", "main")

        assertEquals("turn-2", thread.turnId)
        assertTrue(thread.acceptsInput)
        assertEquals(
            listOf(
                CodexTeamThread.EntryKind.Task,
                CodexTeamThread.EntryKind.ReasoningSummary,
                CodexTeamThread.EntryKind.Tool,
                CodexTeamThread.EntryKind.ToolResult,
                CodexTeamThread.EntryKind.Reply
            ),
            thread.entries.map { it.kind }
        )
        assertTrue(thread.entries.none { it.text.contains("private chain") })
        assertTrue(thread.entries.all { !it.text.contains("sk-secret") && !it.text.contains("sk-output") && !it.text.contains("sk-live") })
        assertTrue(thread.entries.any { it.text == "先检查 [已隐藏]" })
    }

    @Test fun onlyDirectChildOfCurrentProtocolThreadCanBeRead() {
        val result = response(thread("child", "other-session", "other-parent", "active", true, "turn", "[]"))

        val failure = runCatching {
            CodexTeamThread.fromReadResponse(result, "protocol-session", "child", "main")
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
    }

    @Test fun endedThreadDoesNotAcceptInput() {
        val result = response(thread("child", "protocol-session", "main", "idle", true, null, """
            [{"id":"turn-1","status":"completed","items":[]}]
        """))

        val thread = CodexTeamThread.fromReadResponse(result, "protocol-session", "child", "main")

        assertFalse(thread.acceptsInput)
        assertEquals(null, thread.turnId)
    }

    @Test fun teamSteerUsesCurrentBoundAppServerAndExpectedTurn() = runBlocking {
        val backend = CodexBackend(mockk(), runtimeProfile = ContainerProfile.BUILTIN_ALPINE)
        val parent = response(thread("main", "protocol-session", null, "active", false, null, "[]"))
        val child = response(thread("child", "protocol-session", "main", "active", true, "turn-2", "[]"))
        coEvery { anyConstructed<CodexAppServerClient>().request(CodexMethods.THREAD_START, any()) } returns parent
        coEvery { anyConstructed<CodexAppServerClient>().request("thread/read", any(), false) } answers {
            val id = secondArg<JsonObject>()["threadId"]!!.jsonPrimitive.content
            if (id == "main") parent else child
        }
        coEvery { anyConstructed<CodexAppServerClient>().request(CodexMethods.TURN_STEER, any(), false) } returns
            Json.parseToJsonElement("""{"turnId":"turn-2"}""").jsonObject

        backend.open(null, sessionId = "local-session", team = true)
        assertTrue(runCatching { backend.teamSteer("other-session", "child", "turn-2", "test") }.isFailure)
        assertTrue(runCatching { backend.teamSteer("local-session", "child", "stale", "test") }.isFailure)
        backend.teamSteer("local-session", "child", "turn-2", "继续检查")

        coVerify {
            anyConstructed<CodexAppServerClient>().request(
                CodexMethods.TURN_STEER,
                match<JsonObject> { params ->
                    params["threadId"]?.jsonPrimitive?.content == "child" &&
                        params["expectedTurnId"]?.jsonPrimitive?.content == "turn-2"
                },
                false
            )
        }
        backend.close()
    }

    private fun response(thread: String): JsonObject =
        json.parseToJsonElement("""{"thread":$thread,"modelProvider":"openai"}""").jsonObject

    private fun thread(
        id: String,
        sessionId: String,
        parentThreadId: String?,
        status: String,
        acceptsInput: Boolean,
        activeTurnId: String?,
        items: String
    ): String {
        val parent = parentThreadId?.let { "\"$it\"" } ?: "null"
        val turns = if (activeTurnId == null) items else
            "[{\"id\":\"$activeTurnId\",\"status\":\"inProgress\",\"items\":$items}]"
        return """{"id":"$id","sessionId":"$sessionId","parentThreadId":$parent,"status":{"type":"$status"},"canAcceptDirectInput":$acceptsInput,"modelProvider":"openai","turns":$turns}"""
    }
}
