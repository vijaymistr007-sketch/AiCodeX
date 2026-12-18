package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CodexProgressTest {
    @Test fun reviewScopes() {
        assertEquals(JsonPrimitive("uncommittedChanges"), reviewTarget("")["type"])
        assertEquals(JsonPrimitive("main"), reviewTarget("branch main")["branch"])
        assertEquals(JsonPrimitive("987abcd"), reviewTarget("commit 987abcd")["sha"])
        assertEquals(JsonPrimitive("check changes"), reviewTarget("check changes")["instructions"])
        assertTrue(runCatching { reviewTarget("commit") }.isFailure)
    }

    @Test fun planKeepsOrderAndStatus() {
        val input = Json.parseToJsonElement("""{"plan":[{"step":"read","status":"completed"},{"step":"run","status":"inProgress"}]}""").jsonObject
        val snapshot = Json.parseToJsonElement(codexPlan(input)!!).jsonObject
        assertEquals(JsonPrimitive(1), snapshot["completed"])
        assertEquals(JsonPrimitive("in_progress"), snapshot.getValue("items").jsonArray[1].jsonObject["status"])
        assertNull(codexPlan(buildJsonObject {}))
    }

    @Test fun workerReportsFollowReceiver() {
        val item = Json.parseToJsonElement("""{"tool":"wait","receiverThreadIds":["a"],"agentsStates":{"a":{"status":"completed","message":"done"},"b":{"message":"unrelated"}}}""").jsonObject
        assertEquals("wait · \na  completed\ndone", agentProgress(item))
    }
}
