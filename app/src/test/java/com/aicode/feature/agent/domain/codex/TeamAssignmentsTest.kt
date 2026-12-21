package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class TeamAssignmentsTest {
    private val activity = Json.parseToJsonElement("""{"type":"subAgentActivity","kind":"started","id":"call1","agentThreadId":"child"}""").jsonObject
    private fun raw(text: String, type: String = "function_call") = buildJsonObject {
        put("turnId", "turn")
        putJsonObject("item") {
            put("type", type)
            put("namespace", "collaboration")
            put("name", "spawn_agent")
            put("call_id", "call1")
            put("arguments", buildJsonObject { put("message", text) }.toString())
        }
    }

    @Test fun assignmentRequiresMatchingThreadTurnAndCallAndIsConsumedOnce() {
        val tasks = TeamAssignments()
        tasks.capture("main", raw("inspect"))
        assertSame(activity, tasks.attach("other", "turn", activity))
        assertSame(activity, tasks.attach("main", "old", activity))
        val result = tasks.attach("main", "turn", activity)
        assertEquals(JsonPrimitive("inspect"), result["task"])
        assertSame(activity, tasks.attach("main", "turn", activity))
        tasks.capture("main", raw("inspect"))
        tasks.finish("main", "turn")
        assertSame(activity, tasks.attach("main", "turn", activity))
    }

    @Test fun rawReasoningIsIgnoredAndSensitiveAssignmentsAreHidden() {
        val tasks = TeamAssignments()
        tasks.capture("main", raw("private", "reasoning"))
        assertSame(activity, tasks.attach("main", "turn", activity))
        tasks.capture("main", raw("password=PRIVATE"))
        assertFalse(tasks.attach("main", "turn", activity).toString().contains("PRIVATE"))
    }
}
