package com.aicode.feature.settings.presentation

import com.aicode.feature.agent.domain.codex.CodexProviderStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexProviderOptionsTest {
    @Test fun streamOverrideSurvivesReloadAndCanBeCleared() = runBlocking {
        var bytes: ByteArray? = null
        fun store() = CodexProviderStore({ bytes }, { bytes = it })
        val first = store()
        val url = "https://api.openai.com/v1"
        first.save(null, "Test", url, "model", "fixture")
        val id = first.providers.value.single().id
        assertFalse(first.launchConfig()!!.args.any { "timeout" in it })
        first.save(id, "Test", url, "model", "", 600)
        val restored = store()
        assertEquals(600, restored.providers.value.single().streamIdleSeconds)
        val args = restored.launchConfig()!!.args
        assertEquals(listOf("-c", "model_providers.$id.stream_idle_timeout_ms=600000"), args.takeLast(2))
        assertFalse(args.any { "request_timeout" in it })
        assertTrue(runCatching { restored.save(id, "Test", url, "model", "", 0) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(args, restored.launchConfig()!!.args)
        restored.save(id, "Test", url, "model", "", null)
        assertFalse(store().launchConfig()!!.args.any { "timeout" in it })
        restored.select(null)
        assertNull(restored.launchConfig())
    }

    @Test fun searchIsLiteralAndPreservesOrder() {
        val models = listOf("A.2", "a12", "a.1")
        assertEquals(listOf("A.2", "a.1"), filterCodexModels(models, " a. "))
        assertTrue(filterCodexModels(models, "missing").isEmpty())
        assertEquals(models, filterCodexModels(models, " "))
    }
}
