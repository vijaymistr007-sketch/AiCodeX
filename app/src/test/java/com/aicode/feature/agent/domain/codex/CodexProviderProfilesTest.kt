package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexProviderProfilesTest {
    private var bytes: ByteArray? = null
    private fun store() = CodexProviderStore({ bytes }, { bytes = it })
    private val url = "https://api.openai.com/v1"

    private suspend fun assertWindow(expected: Int?) {
        val args = store().launchConfig()!!.args
        val pairs = args.chunked(2).filter { pair -> pair.any { "context_window" in it } }
        assertEquals(expected?.let { listOf(listOf("-c", "model_context_window=$it")) }.orEmpty(), pairs)
    }

    @Test fun legacyDataCanBeUpdatedAndCleared() = runBlocking {
        bytes = """{"activeId":"p","entries":[{
            "provider":{"id":"p","name":"Test","baseUrl":"$url","model":"a"},
            "apiKey":"fixture","revision":"old"
        }]}""".encodeToByteArray()
        val first = store()
        assertNull(first.providers.value.single().profiles)
        assertWindow(null)
        for (size in listOf(32000, 64000)) {
            val profiles = mapOf("a" to CodexModelProfile(contextWindow = size))
            first.save("p", "Test", url, "a", "", profiles = profiles)
            assertEquals(listOf("a"), first.providers.value.single().availableModelIds())
            assertWindow(size)
        }
        first.save("p", "Test", url, "a", "", profiles = emptyMap())
        assertTrue(store().providers.value.single().profiles.orEmpty().isEmpty())
        assertWindow(null)
    }

    @Test fun onlySelectedModelOverridesContextAfterReload() = runBlocking {
        val profiles = mapOf(
            "a" to CodexModelProfile(contextWindow = 32000),
            "b" to CodexModelProfile(contextWindow = 64000),
            "c" to CodexModelProfile(contextWindow = null)
        )
        store().save(null, "Test", url, "a", "fixture", profiles = profiles)
        assertWindow(32000)
        val restored = store()
        assertTrue("model_context_window=64000" in restored.launchConfig(modelOverride = "b")!!.args)
        assertTrue(restored.launchConfig(modelOverride = "c")!!.args.none { it.startsWith("model_context_window=") })
        val id = restored.providers.value.single().id
        restored.save(id, "Test", url, "b", "")
        assertWindow(64000)
        restored.save(id, "Test", url, "c", "")
        assertWindow(null)
        restored.save(id, "Test", url, "d", "")
        assertWindow(null)
    }

    @Test fun runtimePreferencesUseNativeKeysAndDoNotOverrideBuiltinProviders() {
        val options = listOf("-c", "model_post_turn_compact_threshold_percent=76", "-c", "goals.max_goal_token_budget=12000")
        assertEquals(options, codexRuntimeArgs(76, 12000, null, 3))
        assertEquals(options + listOf("-c", "model_providers.custom_a.request_max_retries=0",
            "-c", "model_providers.custom_a.stream_max_retries=0"), codexRuntimeArgs(76, 12000, "custom_a", 0))
        assertTrue(codexRuntimeArgs(null, null, null, null).isEmpty())
    }

    @Test fun modelIdsPersistSeparatelyFromModelProfiles() = runBlocking {
        val first = store()
        val profiles = mapOf("a" to CodexModelProfile(contextWindow = 32000))
        first.save(null, "Test", url, "a", "fixture", profiles = profiles, modelIds = listOf("a", "b", "c"))
        val restored = store()
        val id = restored.providers.value.single().id
        assertEquals(listOf("a", "b", "c"), restored.providers.value.single().modelIds)
        restored.save(id, "Test", url, "b", "", profiles = profiles, modelIds = listOf("b", "c"))
        assertEquals(listOf("b", "c"), store().providers.value.single().modelIds)
        assertEquals("b", store().providers.value.single().model)
    }

    @Test fun modelListRequiresUniqueIdsAndContainsItsDefault() = runBlocking {
        val first = runCatching {
            store().save(null, "Test", url, "a", "fixture", modelIds = listOf("a", "a"))
        }
        assertTrue(first.isFailure)
        val second = runCatching {
            store().save(null, "Test", url, "a", "fixture", modelIds = listOf("b"))
        }
        assertTrue(second.isFailure)
        assertTrue(store().providers.value.isEmpty())
    }

    @Test fun invalidWindowDoesNotOverwriteSavedProfile() = runBlocking {
        val first = store()
        val valid = mapOf("a" to CodexModelProfile(contextWindow = 32000))
        first.save(null, "Test", url, "a", "fixture", profiles = valid)
        val id = first.providers.value.single().id
        val invalid = mapOf("a" to CodexModelProfile(contextWindow = 0))
        val result = runCatching { first.save(id, "Test", url, "a", "", profiles = invalid) }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertWindow(32000)
    }
}
