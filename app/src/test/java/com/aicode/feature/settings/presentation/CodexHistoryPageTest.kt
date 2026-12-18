package com.aicode.feature.settings.presentation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CodexHistoryPageTest {
    @Test fun preservesOrderFirstDuplicateAndCursorDespiteMalformedItems() {
        val page = Json.parseToJsonElement("""{"data":[null,{},42,{"id":[]},
            {"id":"b","items":[null,{"type":"agentMessage","text":"first"}]},
            {"id":"a","items":false,"error":{"message":"failure"}},
            {"id":"b","items":[]}
        ],"nextCursor":"older"}""").jsonObject
        val (rows, cursor) = codexHistoryPage(page)
        assertEquals(listOf("b", "a"), rows.keys.toList())
        assertEquals("Codex\nfirst", rows["b"])
        assertTrue(rows.getValue("a").contains("failure"))
        assertEquals("older", cursor)
    }

    @Test fun invalidCursorEndsPagination() {
        val page = Json.parseToJsonElement("""{"data":[],"nextCursor":{}}""").jsonObject
        assertNull(codexHistoryPage(page).second)
    }
}
