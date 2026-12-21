package com.aicode.feature.agent.domain.codex

import com.aicode.feature.agent.domain.container.ContainerProfile
import com.aicode.feature.agent.domain.container.LinuxContainerEngine
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexAppServerClientTest {
    private val profile = ContainerProfile.BUILTIN_ALPINE

    private fun client(script: String): CodexAppServerClient {
        val engine = mockk<LinuxContainerEngine>()
        coEvery { engine.prepareCodex(profile, false) } returns "codex"
        every { engine.startStdioProcess("codex", any(), null, any(), profile, null) } answers {
            ProcessBuilder("sh", "-c", script).start()
        }
        return CodexAppServerClient(engine, null)
    }

    @Test fun exitDrainsStderrAndRejectsReuse() = runBlocking {
        val client = client("""
            read -r request
            i=0
            while [ "${'$'}i" -lt 5000 ]; do
                echo 'permission denied private-value' >&2
                i=${'$'}((i+1))
            done
            exit 17
        """.trimIndent())
        try {
            val failure = async(start = CoroutineStart.UNDISPATCHED) {
                client.events.first { it is CodexEvent.TurnFailed } as CodexEvent.TurnFailed
            }
            withTimeout(10_000) {
                assertTrue(runCatching { client.request("initialize") }.exceptionOrNull() is CodexException)
                val message = failure.await().message
                assertTrue(message.contains("exitCode=17"))
                assertTrue(message.contains("permission denied"))
                assertFalse(message.contains("private-value"))
                assertFalse(client.runningIn(profile))
                assertTrue(runCatching { client.start() }.exceptionOrNull() is CodexException)
            }
        } finally {
            client.close()
        }
    }

    @Test fun closeUnblocksFullStdinAndIsIdempotent() = runBlocking {
        val client = client("exec sleep 15")
        try {
            client.start()
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { client.request("initialize", buildJsonObject { put("data", "x".repeat(1048576)) }) }
            }
            withTimeout(3_000) {
                client.close()
                client.close()
                assertTrue(pending.await().exceptionOrNull() is CodexException)
            }
        } finally {
            client.close()
        }
    }

    @Test fun cancellingBlockedHistoryQueryKeepsChatAlive() = checkCancelledRead("thread/turns/list")

    @Test fun leavingMemberPageDuringBlockedThreadReadKeepsChatAlive() = checkCancelledRead("thread/read")

    private fun checkCancelledRead(method: String) = runBlocking {
        val client = client("exec sleep 15")
        try {
            client.start()
            val query = async(start = CoroutineStart.UNDISPATCHED) {
                client.request(method, buildJsonObject { put("data", "x".repeat(1048576)) }, false)
            }
            withTimeout(3_000) { query.cancelAndJoin() }
            assertTrue(client.runningIn(profile))
            assertFalse(client.disconnected.isCompleted)
        } finally {
            client.close()
        }
    }

    @Test fun cancellationBeforeTurnIdInvalidatesProcess() = runBlocking {
        val client = client("read -r request; read -r next")
        try {
            val request = async(start = CoroutineStart.UNDISPATCHED) { client.request(CodexMethods.TURN_START) }
            assertTrue(client.runningIn(profile))
            withTimeout(3_000) { request.cancelAndJoin() }
            assertFalse(client.runningIn(profile))
        } finally {
            client.close()
        }
    }
}
