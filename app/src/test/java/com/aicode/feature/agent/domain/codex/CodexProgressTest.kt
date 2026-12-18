package com.aicode.feature.agent.domain.codex

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CodexProgressTest {
    @Test fun hookRunKeepsIdAndReportsFailure() {
        val start = Json.parseToJsonElement("""{"run":{"id":"a","eventName":"stop","status":"running","durationMs":null}}""").jsonObject
        val end = Json.parseToJsonElement("""{"run":{"id":"a","eventName":"stop","status":"failed","durationMs":8,"statusMessage":"检查失败","entries":[{"kind":"error","text":"格式错误"}]}}""").jsonObject
        assertEquals("a" to "Hook · stop · 运行中", hookProgress(start))
        assertEquals("a" to "Hook · stop · 失败 · 8 ms\n检查失败\n[error] 格式错误", hookProgress(end))
        assertNull(hookProgress(buildJsonObject { putJsonObject("run") {} }))
    }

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

    @Test fun fileChangePatchUsesExistingItemDisplayShape() {
        val params = Json.parseToJsonElement("""{"threadId":"t","turnId":"u","itemId":"i","changes":[{"path":"a.kt","kind":{"type":"update","move_path":null},"diff":"@@"}]}""").jsonObject
        val item = fileChangePatchItem(params, "i")
        assertEquals(JsonPrimitive("fileChange"), item["type"])
        assertEquals(JsonPrimitive("i"), item["id"])
        assertEquals(params["changes"], item["changes"])
    }

    @Test fun workerReportsFollowReceiver() {
        val item = Json.parseToJsonElement("""{"tool":"wait","receiverThreadIds":["a"],"agentsStates":{"a":{"status":"completed","message":"done"},"b":{"message":"unrelated"}}}""").jsonObject
        val report = Json.parseToJsonElement(agentProgress(item)).jsonObject
        assertEquals(JsonPrimitive("wait"), report["tool"])
        assertEquals(Json.parseToJsonElement("""{"a":{"status":"completed","message":"done"}}"""), report["agents"])
    }
}
