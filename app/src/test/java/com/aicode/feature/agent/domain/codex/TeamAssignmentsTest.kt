package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class TeamAssignmentsTest {
    private val activity = Json.parseToJsonElement("""{"type":"subAgentActivity","kind":"started","id":"call1","agentThreadId":"child"}""").jsonObject
    private fun raw(text: String, type: String = "function_call", name: String = "spawn_agent") = buildJsonObject {
        put("turnId", "turn")
        putJsonObject("item") {
            put("type", type)
            put("namespace", "collaboration")
            put("name", name)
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

    @Test fun completedV2InteractionsLinkBothDirectionsToTheMemberOnly() {
        val tasks = TeamAssignments()
        val progress = CodexChildProgress()
        progress.observe(CodexEvent.ItemStarted("main", activity, "turn"), "main")
        progress.observe(CodexEvent.TurnStarted("child", "turn"), "main")
        for ((sender, receiver, kind) in listOf(Triple("child", "main", "question"), Triple("main", "child", "answer"))) {
            val interaction = JsonObject(activity + mapOf("kind" to JsonPrimitive("interacted"), "agentThreadId" to JsonPrimitive(receiver)))
            tasks.capture(sender, raw("hello", name = "send_message"))
            assertSame(interaction, tasks.attach(sender, "turn", interaction))
            val item = tasks.attach(sender, "turn", interaction, completed = true)
            val event = CodexEvent.ItemCompleted(sender, item, "turn")
            progress.observe(event, "main")
            val entry = progress.log(event, "main").single().second
            assertEquals("child", entry.threadId)
            assertEquals(kind, entry.kind)
            assertEquals("hello", entry.text)
            assertSame(interaction, tasks.attach(sender, "turn", interaction, completed = true))
        }
    }

    @Test fun rawReasoningIsIgnoredAndSensitiveAssignmentsAreHidden() {
        val tasks = TeamAssignments()
        tasks.capture("main", raw("private", "reasoning"))
        assertSame(activity, tasks.attach("main", "turn", activity))
        tasks.capture("main", raw("password=PRIVATE"))
        assertFalse(tasks.attach("main", "turn", activity).toString().contains("PRIVATE"))
    }
}
