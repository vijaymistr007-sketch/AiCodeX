package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexSessionProviderTest {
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
            "features":{"apps":false,"plugins":false,"tool_search":false},
            "mcp_servers":{"demo":{"enabled":false},"other.server":{"enabled":false}}
        }"""), deepSeekConfig(setOf("demo", "other.server")))
    }
}
