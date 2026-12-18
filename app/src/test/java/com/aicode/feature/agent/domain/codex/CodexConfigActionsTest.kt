package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

class CodexConfigActionsTest {
    @Test fun readsAllPagesAndSkipsRemovedFeatures() = runBlocking {
        val requests = mutableListOf<String?>()
        val result = runtimeFeatures { params ->
            requests += params["cursor"]?.jsonPrimitive?.content
            check(requests.size <= 2)
            val response = if (requests.size == 1) {
                """{"data":[{"stage":"removed"},{"stage":"beta","name":"one","enabled":true}],"nextCursor":"next"}"""
            } else {
                """{"data":[{"stage":"underDevelopment","name":"two","enabled":false}],"nextCursor":null}"""
            }
            Json.parseToJsonElement(response).jsonObject
        }
        assertEquals(listOf(null, "next"), requests)
        assertEquals(listOf("one" to true, "two" to false), result.map { it.name to it.enabled })
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsRepeatedCursor() {
        runBlocking {
            runtimeFeatures { Json.parseToJsonElement("""{"data":[],"nextCursor":"loop"}""").jsonObject }
        }
    }

    @Test fun keepsOriginalMigrationDetails() {
        val item = Json.parseToJsonElement("""{"itemType":"CONFIG","cwd":null,"details":{"key":"value"}}""").jsonObject
        assertEquals(JsonArray(listOf(item)), migrationParams(listOf(item))["migrationItems"])
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptySelection() { migrationParams(emptyList()) }
}
