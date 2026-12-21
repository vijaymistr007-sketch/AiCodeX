package com.aicode.feature.agent.presentation.component

import org.junit.Assert.*
import org.junit.Test

class CodexAgentsCardTest {
    private fun row(member: String) = """{"tool":"wait","status":"completed","agents":{"a":$member}}"""

    private val full = row("""{"name":"check","model":"small","turnId":"t1","status":"completed","message":"done",
        "startedAt":100,"endedAt":150,"tokens":45,"files":["old.kt"],"activity":"inspect"}""")

    @Test fun unknownFieldsAndSparseStatusKeepCompleteMemberData() {
        val sparse = """{"tool":"wait","status":"completed","future":[1],"agents":{"a":{"status":"shutdown","newField":{}}}}"""
        val merged = mergeAgentSnapshots(listOf(full, sparse)).single().second
        assertEquals(AgentOutput("shutdown", "done", "check", "small", 100L, 150L, 45L, listOf("old.kt"), "inspect", "t1"), merged)
        assertEquals("", parseAgentSnapshot(sparse)!!.agents.getValue("a").turnId)
    }

    @Test fun sameTurnPartialReportsKeepStreamingTextAndMergeFiles() {
        val partial = row("""{"turnId":"t1","status":"running","message":"part","files":["a.kt"],"tokens":12}""")
        val update = row("""{"turnId":"t1","status":"running","message":"","files":["a.kt","b.kt"]}""")
        val last = row("""{"status":"completed","endedAt":200}""")
        val merged = mergeAgentSnapshots(listOf(partial, update, last)).single().second
        assertEquals(AgentOutput("completed", "part", endedAt = 200L, tokens = 12L, files = listOf("a.kt", "b.kt"), turnId = "t1"), merged)
    }

    @Test fun differentTurnNeverInheritsOldReplyOrMeasurementsEvenWhenStartWasMissed() {
        val sparse = row("""{"turnId":"t2","status":"completed","message":""}""")
        val merged = mergeAgentSnapshots(listOf(full, sparse)).single().second
        assertEquals(AgentOutput("completed", "", "check", "small", turnId = "t2"), merged)
    }

    @Test fun legacyRestartOrChangedStartTimeAlsoSeparatesTurns() {
        val restart = row("""{"status":"running","message":""}""")
        val done = row("""{"status":"completed","message":""}""")
        val expected = AgentOutput("completed", "", "check", "small")
        assertEquals(expected, mergeAgentSnapshots(listOf(full, restart, done)).single().second)
        val newer = row("""{"status":"completed","startedAt":300}""")
        assertEquals(expected.copy(startedAt = 300L), mergeAgentSnapshots(listOf(full, newer)).single().second)
    }
}
