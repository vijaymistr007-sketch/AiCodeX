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

    @Test fun sandboxFailureRequiresAnExplicitOneTimeCommandDecision() = runBlocking {
        val manager = CodexApprovalManager(1_000)
        val request = CodexServerRequest(JsonPrimitive(1), CodexMethods.COMMAND_EXEC_APPROVAL, buildJsonObject {
            put("command", "pwd")
        })
        val task = async(start = CoroutineStart.UNDISPATCHED) {
            manager.reply("s", request, auto = true, sandboxFailed = true)
        }
        val pending = manager.pendingRequest.value!!
        assertTrue(CodexApprovalDecision.ACCEPT_FOR_SESSION !in pending.decisions)
        manager.resolve(pending.id, CodexApprovalDecision.DECLINE)
        assertEquals(request.declined(), task.await())
        assertEquals(JsonPrimitive("accept"), manager.reply("s", request, auto = true)["decision"])
        val permissions = request.copy(method = CodexMethods.PERMISSIONS_APPROVAL, params = buildJsonObject {
            putJsonObject("permissions") { putJsonObject("network") { put("enabled", true) } }
        })
        val extra = async(start = CoroutineStart.UNDISPATCHED) {
            manager.reply("s", permissions, auto = true, sandboxFailed = true)
        }
        val prompt = manager.pendingRequest.value!!
        assertTrue(CodexApprovalDecision.ACCEPT_FOR_SESSION !in prompt.decisions)
        manager.resolve(prompt.id, CodexApprovalDecision.DECLINE)
        assertEquals(permissions.declined(), extra.await())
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
        manager.resolve(manager.pendingRequest.value!!.id, CodexApprovalDecision.ACCEPT_FOR_SESSION)
        assertEquals(request.params["permissions"], response.await()["permissions"])
        assertEquals(JsonPrimitive("session"), response.await()["scope"])
        assertEquals("{}", request.declined()["permissions"].toString())
    }

    @Test fun sameRpcIdIsIndependentAcrossSessions() = runBlocking {
        val manager = CodexApprovalManager(1_000)
        val request = PendingCodexApproval(JsonPrimitive(1), "a", CodexMethods.COMMAND_EXEC_APPROVAL, "", "")
        val first = async(start = CoroutineStart.UNDISPATCHED) { manager.awaitApproval(request) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { manager.awaitApproval(request.copy(sessionId = "b")) }
        val (a, b) = manager.pendingRequests.value
        assertTrue(a.id != b.id)
        assertEquals(CodexApprovalDecision.DECLINE, manager.awaitApproval(request))
        manager.resolve(b.id, CodexApprovalDecision.ACCEPT)
        assertEquals(listOf(a), manager.pendingRequests.value)
        manager.resolve(a.id, CodexApprovalDecision.CANCEL)
        assertEquals(CodexApprovalDecision.CANCEL, first.await())
        assertEquals(CodexApprovalDecision.ACCEPT, second.await())
        assertTrue(manager.pendingRequests.value.isEmpty())
    }

    @Test fun reusedRpcIdIgnoresPreviousDecisionAndCleanup() = runBlocking {
        val manager = CodexApprovalManager(1_000)
        val request = PendingCodexApproval(JsonPrimitive("x"), "a", CodexMethods.COMMAND_EXEC_APPROVAL, "", "")
        val first = async(start = CoroutineStart.UNDISPATCHED) { manager.awaitApproval(request) }
        val old = manager.pendingRequest.value!!.id
        manager.resolve(old, CodexApprovalDecision.DECLINE)
        val next = async(start = CoroutineStart.UNDISPATCHED) { manager.awaitApproval(request) }
        val current = manager.pendingRequest.value!!.id
        assertEquals(CodexApprovalDecision.DECLINE, first.await())
        manager.resolve(old, CodexApprovalDecision.ACCEPT)
        manager.resolve(request.id, CodexApprovalDecision.ACCEPT)
        assertEquals(current, manager.pendingRequest.value?.id)
        manager.resolve(current, CodexApprovalDecision.CANCEL)
        assertEquals(CodexApprovalDecision.CANCEL, next.await())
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
