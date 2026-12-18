package com.aicode.feature.settings.presentation

import com.aicode.feature.agent.domain.codex.CodexModelProfile
import com.aicode.feature.agent.domain.codex.CodexProviderQuery
import org.junit.Assert.*
import org.junit.Test

class CodexModelEditorTest {
    private val id = "deepseekv4.1-flash-1214"
    private val url = "https://provider.invalid/v1"
    private val empty = CodexModelProfile(tools = false, reasoning = false)
    private val entries = CodexProviderQuery.parseModels(CodexProviderQuery.parseResponse("""
        {"data":[{"id":"$id","limit":{"context":65536,"input":57344,"output":8192},
          "cost":{"input":0.4,"output":1.2,"cache_read":0.04,"cache_write":0},
          "modalities":{"input":["text","image"],"output":["text"]},"tool_call":true,
          "efforts":["none","low","high","unknown"]}]}
    """))

    @Test fun onlyExactIdUsesReturnedValues() {
        assertEquals(CodexModelProfile(65536, 57344, 8192, 0.4, 1.2, 0.04, 0.0,
            imageInput = true, canDisable = true, efforts = setOf("low", "high")),
            codexDraft(" $id ", null, entries))
        for (other in listOf(id.uppercase(), "proxy/$id", "$id-extra", id.dropLast(1))) {
            assertEquals(empty, codexDraft(other, null, entries))
        }
    }

    @Test fun idOnlyNeverGuessesEvenForKnownNames() {
        val bare = CodexProviderQuery.parseModels(CodexProviderQuery.parseResponse(
            """{"data":[{"id":"$id"},{"id":"gpt-5.2"},{"id":"$id"}]}"""))
        assertEquals(listOf(id, "gpt-5.2"), bare.keys.toList())
        bare.keys.forEach {
            assertNull(bare[it])
            assertEquals(empty, codexDraft(it, null, bare))
        }
    }

    @Test fun catalogRequiresProviderAndEndpoint() {
        val catalog = CodexCatalog("a", url, entries)
        assertSame(entries, catalog.forProvider("a", "$url/"))
        assertTrue(catalog.forProvider("b", url).isEmpty())
        assertTrue(catalog.forProvider(null, url).isEmpty())
        assertTrue(catalog.forProvider("a", "$url/other").isEmpty())
    }

    @Test fun existingProfileWinsUntilReset() {
        val edited = empty.copy(contextWindow = 8192, inputPrice = 0.0)
        assertSame(edited, codexDraft(id, edited, entries))
        assertSame(entries[id], codexDraft(id, null, entries))
    }
}
