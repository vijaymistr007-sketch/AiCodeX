package com.aicode.feature.agent.domain.codex

import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CodexSessionPagingTest {
    private val backend = CodexBackend(mockk())
    private fun page(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test fun modelsFollowEmptyPagesAndKeepFirstId() = runBlocking {
        val requests = mutableListOf<String?>()
        val models = backend.collectModels { params ->
            requests.add(params["cursor"]?.jsonPrimitive?.content)
            when (requests.size) {
                1 -> page("""{"data":[{"id":"m","displayName":"First"}],"nextCursor":"a"}""")
                2 -> page("""{"data":[],"nextCursor":"b"}""")
                else -> page("""{"data":[{"id":"m"},{"id":"n","defaultReasoningEffort":null}],"nextCursor":" "}""")
            }
        }
        assertEquals(listOf(null, "a", "b"), requests)
        assertEquals(listOf("First", "n"), models.map { it.displayName })
        assertNull(models.last().defaultEffort)
    }

    @Test fun modelCycleFailsWithoutPartialSuccess() {
        val cursors = listOf("a", "b", "a").iterator()
        assertThrows(IllegalStateException::class.java) {
            runBlocking { backend.collectModels { page("""{"data":[],"nextCursor":"${cursors.next()}"}""") } }
        }
        assertFalse(cursors.hasNext())
    }

    @Test fun threadNamesAndIds() {
        val result = backend.threadPage(page("""{"data":[{"id":"t","name":"New","title":"Old"},{"id":"t"}],"nextCursor":null}"""))
        assertEquals("New", result.threads.single().title)
        assertNull(result.nextCursor)
    }

    @Test fun repeatedCursorStopsPaging() {
        val pages = CodexCursors()
        assertTrue(pages.advance("a"))
        assertTrue(pages.advance("b"))
        assertEquals("b", pages.next)
        assertFalse(pages.advance("a"))
        assertNull(pages.next)
    }
}
