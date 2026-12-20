package com.aicode.feature.agent.domain.codex

import com.aicode.feature.agent.domain.container.ContainerProfile
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.Runs
import io.mockk.unmockkConstructor
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

class CodexBackendStartupTest {
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var backend: CodexBackend

    @Before fun prepare() {
        mockkConstructor(CodexAppServerClient::class)
        backend = CodexBackend(mockk(), runtimeProfile = ContainerProfile.BUILTIN_ALPINE)
        every { anyConstructed<CodexAppServerClient>().close() } just Runs
        every { anyConstructed<CodexAppServerClient>().disconnected } returns
            CompletableDeferred<String>().apply { complete("stopped") }
        coEvery { anyConstructed<CodexAppServerClient>().initialize() } returns Unit
        coEvery { anyConstructed<CodexAppServerClient>().request(CodexMethods.THREAD_START, any()) } returns
            Json.parseToJsonElement("""{"thread":{"id":"main","modelProvider":"openai"},"modelProvider":"openai"}""").jsonObject
    }

    @After fun release() {
        backend.close()
        unmockkConstructor(CodexAppServerClient::class)
    }

    @Test fun successfulStartupDoesNotStartAnotherClient() = runBlocking {
        assertEquals("main", backend.open(null).threadId)
        coVerify(exactly = 1) { anyConstructed<CodexAppServerClient>().request(CodexMethods.THREAD_START, any()) }
        coVerify(exactly = 2) { anyConstructed<CodexAppServerClient>().initialize() }
        verify(exactly = 0) { anyConstructed<CodexAppServerClient>().close() }
    }

    @Test fun openingAnotherChatKeepsFirstClientUntilItsRunFinishes() = runBlocking {
        val first = backend.open(null, sessionId = "first")
        val second = backend.open(null, sessionId = "second")
        verify(exactly = 0) { anyConstructed<CodexAppServerClient>().close() }
        backend.releaseRun("first", second)
        verify(exactly = 0) { anyConstructed<CodexAppServerClient>().close() }
        backend.releaseRun("first", first)
        backend.releaseRun("second", second)
        verify(exactly = 1) { anyConstructed<CodexAppServerClient>().close() }
        assertEquals("second", backend.compactTarget.value?.sessionId)
    }

    @Test fun ambientClientCheckDoesNotReplaceRunningChat() = runBlocking {
        every { anyConstructed<CodexAppServerClient>().runningIn(any()) } returns true
        val session = backend.open(null, sessionId = "first", providerOverride = true to null)
        assertEquals(true, backend.ensureClient())
        verify(exactly = 0) { anyConstructed<CodexAppServerClient>().close() }
        backend.releaseRun("first", session)
        assertSame(session, backend.open(null, sessionId = "first", providerOverride = true to null))
    }

    @Test fun persistedRootThreadResumesAfterRestartAndRejectsMalformedScope() = runBlocking {
        val directory = temporary.newFolder()
        fun newBackend() = CodexBackend(mockk(), runtimeProfile = ContainerProfile.BUILTIN_ALPINE, threadDirectory = directory)
        backend = newBackend()
        val first = backend.open(null, sessionId = "chat", rootEnabled = true)
        backend.releaseRun("chat", first)
        backend.close()
        val record = directory.listFiles()!!.single()
        val original = record.readText()
        assertEquals(3, original.substringBefore('\n').split(':').size)
        coEvery { anyConstructed<CodexAppServerClient>().request(CodexMethods.THREAD_RESUME, any()) } returns
            Json.parseToJsonElement("""{"thread":{"id":"main","modelProvider":"openai"},"modelProvider":"openai"}""").jsonObject
        backend = newBackend()
        val resumed = backend.open(null, sessionId = "chat", rootEnabled = true)
        assertEquals("main", resumed.threadId)
        backend.releaseRun("chat", resumed)
        coVerify(exactly = 1) { anyConstructed<CodexAppServerClient>().request(CodexMethods.THREAD_RESUME, any()) }
        val invalid = original.replace(":root-enabled:", ":unknown:")
        record.writeText(invalid)
        val failure = runCatching { backend.open(null, sessionId = "chat", rootEnabled = true) }.exceptionOrNull()
        assertEquals("Codex 会话记录损坏", failure?.message)
        assertEquals(invalid, record.readText())
    }

    @Test fun disconnectedInitializationRetriesOnce() = runBlocking {
        var attempts = 0
        coEvery { anyConstructed<CodexAppServerClient>().initialize() } coAnswers {
            if (++attempts == 1) throw CodexException(message = "stopped")
        }
        assertEquals("main", backend.open(null).threadId)
        assertEquals(3, attempts)
        verify(exactly = 1) { anyConstructed<CodexAppServerClient>().close() }
    }

    @Test fun cancellationClosesCandidateWithoutRetry() = runBlocking {
        val failure = CancellationException("cancelled")
        coEvery { anyConstructed<CodexAppServerClient>().initialize() } throws failure
        assertSame(failure, runCatching { backend.open(null) }.exceptionOrNull())
        coVerify(exactly = 1) { anyConstructed<CodexAppServerClient>().initialize() }
        verify(exactly = 1) { anyConstructed<CodexAppServerClient>().close() }
    }

    @Test fun threadCreationFailureIsNotReplayed() = runBlocking {
        val failure = CodexException(message = "stopped after thread creation")
        coEvery { anyConstructed<CodexAppServerClient>().request(CodexMethods.THREAD_START, any()) } throws failure
        assertSame(failure, runCatching { backend.open(null) }.exceptionOrNull())
        coVerify(exactly = 1) { anyConstructed<CodexAppServerClient>().request(CodexMethods.THREAD_START, any()) }
        verify(exactly = 1) { anyConstructed<CodexAppServerClient>().close() }
    }

    @Test fun configurationErrorKeepsOriginalFailure() = runBlocking {
        val failure = CodexException(rpcCode = -32602, message = "invalid configuration")
        coEvery { anyConstructed<CodexAppServerClient>().initialize() } throws failure
        assertSame(failure, runCatching { backend.open(null) }.exceptionOrNull())
        coVerify(exactly = 1) { anyConstructed<CodexAppServerClient>().initialize() }
    }
}
