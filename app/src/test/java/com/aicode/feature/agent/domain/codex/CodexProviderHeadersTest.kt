package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexProviderHeadersTest {
    private var bytes: ByteArray? = null
    private fun store() = CodexProviderStore({ bytes }, { bytes = it })
    private val url = "https://api.openai.com/v1"
    private val headers = linkedMapOf("X-Token" to "fixture-secret", "X.Space" to "second value")

    @Test fun reloadAndKeyChangesKeepValuesOutOfArgsAndProviderState() = runBlocking {
        val first = store()
        first.save(null, "Test", url, "model", "first", headers = headers)
        val id = first.providers.value.single().id
        first.importKeys(id, "second")
        val keys = first.providers.value.single().keys
        first.selectKey(id, keys.last().id)
        first.deleteKey(id, keys.first().id)
        first.save(id, "Test", "$url/", "model", "")
        val restored = store()
        assertEquals(headers.keys.toList(), restored.headerNames(id))
        assertEquals("second" to headers, restored.requestCredentials(id, url, "", null))
        val launch = restored.launchConfig()!!
        val mapping = launch.args.single { ".env_http_headers=" in it }
        headers.entries.forEachIndexed { index, (name, value) ->
            val variable = "AICODE_CODEX_HEADER_$index"
            assertTrue("\"$name\"=\"$variable\"" in mapping)
            assertEquals(value, launch.env[variable])
            assertFalse(launch.args.any { value in it })
            assertFalse(value in restored.providers.value.toString())
        }
    }

    @Test fun explicitOverridesDoNotPersistUntilSaved() = runBlocking {
        val store = store()
        store.save(null, "Test", url, "model", "first", headers = headers)
        val id = store.providers.value.single().id
        val empty = emptyMap<String, String>()
        assertEquals("other" to empty, store.requestCredentials(id, url, "other", empty))
        assertEquals("first" to headers, store.requestCredentials(id, "$url/", "", null))
        store.save(id, "Test", url, "model", "", headers = empty)
        assertTrue(store.headerNames(id).isEmpty())
        val launch = store.launchConfig()!!
        assertFalse(launch.args.any { "env_http_headers" in it })
        assertEquals(listOf("first"), launch.env.values.toList())
    }

    @Test fun changedPathCannotInheritKeysOrHeaders() = runBlocking {
        val store = store()
        store.save(null, "Test", url, "model", "first\nsecond", headers = headers)
        val id = store.providers.value.single().id
        val other = "$url/other"
        assertTrue(runCatching { store.requestCredentials(id, other, "", null) }.isFailure)
        assertTrue(runCatching { store.save(id, "Test", other, "model", "") }.isFailure)
        val fresh = "new" to emptyMap<String, String>()
        assertEquals(fresh, store.requestCredentials(id, other, "new", null))
        store.save(id, "Test", other, "model", "new")
        assertEquals(1, store.providers.value.single().keys.size)
        assertEquals(fresh, store.requestCredentials(id, other, "", null))
    }

    @Test fun officialClientIdentityIsPersistedAndMappedIntoLaunchHeaders() = runBlocking {
        val store = store()
        store.save(null, "Test", url, "model", "key", officialClient = true)
        val launch = store.launchConfig(codexVersion = "codex-cli 1.2.3")!!
        val mapping = launch.args.single { ".env_http_headers=" in it }
        val headerValues = launch.env.filterKeys { it.startsWith("AICODE_CODEX_HEADER_") }.values
        assertEquals(true, store.providers.value.single().officialClient)
        assertTrue("originator" in mapping)
        assertTrue("User-Agent" in mapping)
        assertTrue("codex_cli_rs" in headerValues)
        assertTrue("codex_cli_rs/1.2.3" in headerValues)

        store.save(store.providers.value.single().id, "Test", url, "model", "", officialClient = false)
        assertFalse(store.launchConfig()!!.args.any { "env_http_headers" in it })
    }

    @Test fun officialClientIdentityAddsHeadersAndPreservesManualOverrides() {
        assertEquals(
            mapOf("X-Token" to "fixture-secret", "originator" to "codex_cli_rs", "User-Agent" to "codex_cli_rs/1.2.3"),
            codexClientHeaders(mapOf("X-Token" to "fixture-secret"), "codex-cli 1.2.3")
        )
        assertEquals(
            mapOf("Originator" to "custom-origin", "user-agent" to "custom-agent"),
            codexClientHeaders(mapOf("Originator" to "custom-origin", "user-agent" to "custom-agent"), null)
        )
    }

    @Test fun invalidHeadersAreRejectedWithoutEchoingValues() = runBlocking {
        val store = store()
        val secret = "fixture-secret"
        listOf(
            mapOf("Bad Name" to secret), mapOf("X-\"" to secret),
            mapOf("AUTHORIZATION" to secret), mapOf("Host" to secret),
            mapOf("Content-Length" to secret), mapOf("Transfer-Encoding" to secret),
            mapOf("X-A" to secret, "x-a" to secret), mapOf("X-A" to "$secret\r\nInjected: yes"),
            mapOf("X-A" to "$secret\u0000"), mapOf("X-A" to " ")
        ).forEach { invalid ->
            val save = runCatching { store.save(null, "Test", url, "model", "key", headers = invalid) }
            val request = runCatching { store.requestCredentials(null, url, "key", invalid) }
            listOf(save.exceptionOrNull(), request.exceptionOrNull()).forEach { error ->
                assertTrue(error is IllegalArgumentException)
                assertFalse(secret in error.toString())
            }
        }
        assertTrue(store.providers.value.isEmpty())
    }
}
