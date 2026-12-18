package com.aicode.feature.agent.domain.codex

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineStart
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexApprovalProtocolTest {
    @Test fun declinedUsesProtocolDecision() = runBlocking {
        val response = CodexServerRequest(JsonPrimitive(1), CodexMethods.COMMAND_EXEC_APPROVAL, buildJsonObject {}).declined()
        assertEquals("decline", response["decision"]?.toString()?.trim('"'))
    }

    @Test fun answersAreReturnedByQuestionId() = runBlocking {
        val request = CodexServerRequest(JsonPrimitive(7), CodexMethods.USER_INPUT_REQUEST, buildJsonObject {
            putJsonArray("questions") { add(buildJsonObject {
                put("id", "choice")
                put("question", "选择")
                putJsonArray("options") { add(buildJsonObject { put("label", "A") }) }
            }) }
        })
        val manager = CodexApprovalManager(1_000)
        val task = async(start = CoroutineStart.UNDISPATCHED) { manager.reply("s1", request, true) }
        manager.pendingRequest.value!!.submitAnswers!!.invoke(mapOf("choice" to "A"))
        val response = task.await()
        assertTrue(response["answers"].toString().contains("choice"))
    }

    @Test fun permissionsUseRequestedScopeAndPreserveStringIds() = runBlocking {
        val manager = CodexApprovalManager(1000)
        val request = CodexServerRequest(JsonPrimitive("a7"), CodexMethods.PERMISSIONS_APPROVAL, buildJsonObject {
            putJsonObject("permissions") { putJsonObject("network") { put("enabled", true) } }
        })
        val response = async(start = CoroutineStart.UNDISPATCHED) { manager.reply("s", request, false) }
        manager.resolve(request.id, CodexApprovalDecision.ACCEPT_FOR_SESSION)
        assertEquals(request.params["permissions"], response.await()["permissions"])
        assertEquals(JsonPrimitive("session"), response.await()["scope"])
        assertEquals("{}", request.declined()["permissions"].toString())
    }

    @Test fun unansweredRequestTimesOutAndIsRemoved() = runBlocking {
        val manager = CodexApprovalManager(10)
        val request = CodexServerRequest(JsonPrimitive(8), CodexMethods.USER_INPUT_REQUEST, buildJsonObject {
            putJsonArray("questions") { add(buildJsonObject { put("id", "q"); put("question", "?") }) }
        })
        val response = manager.reply("s1", request, false)
        assertEquals("{}", response["answers"].toString())
        assertTrue(manager.pendingRequest.value == null)
    }
}
