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
        store().save(null, "Test", url, "model", "key", officialClient = true)
        val restored = store()
        val provider = restored.providers.value.single()
        assertTrue(provider.officialClient)
        val launch = restored.launchConfig()!!
        val mapping = launch.args.single { ".env_http_headers=" in it }
        assertTrue("\"originator\"=\"AICODE_CODEX_HEADER_ORIGINATOR\"" in mapping)
        assertTrue("\"User-Agent\"=\"$CLI_USER_AGENT\"" in mapping)
        val env = codexLaunchEnvironment(launch.env, "/builtin-codex/codex-1.2.3")
        assertEquals("codex_cli_rs", env["AICODE_CODEX_HEADER_ORIGINATOR"])
        assertEquals("codex_cli_rs/1.2.3 (AiCodeX)", env[CLI_USER_AGENT])
        val bundled = codexLaunchEnvironment(launch.env, "/builtin-codex/codex")
        assertTrue(bundled.getValue(CLI_USER_AGENT).matches(Regex("""codex_cli_rs/\d+\.\d+\.\d+ \(AiCodeX\)""")))
        assertFalse("0.0.0" in bundled.getValue(CLI_USER_AGENT))
        assertTrue(restored.requestCredentials(provider.id, url, "", null).second.isEmpty())
        restored.save(provider.id, "Test", url, "model", "", officialClient = false)
        assertFalse(store().launchConfig()!!.args.any { "env_http_headers" in it })
    }

    @Test fun officialClientIdentityPreservesManualOverridesAndIsScopedToProvider() = runBlocking {
        val store = store()
        val manual = linkedMapOf("Originator" to "custom-origin", "user-agent" to "custom-agent")
        store.save(null, "A", url, "model", "key", headers = manual, officialClient = true)
        val id = store.providers.value.single().id
        store.save(null, "B", url, "model", "other")
        assertFalse(store.providers.value.last().officialClient)
        assertFalse(store.launchConfig()!!.args.any { "env_http_headers" in it })
        val launch = store.launchConfig(true to id)!!
        val env = codexLaunchEnvironment(launch.env, "/builtin-codex/codex")
        assertEquals(manual.values.toList(), env.filterKeys { it.startsWith("AICODE_CODEX_HEADER_") }.values.toList())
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
