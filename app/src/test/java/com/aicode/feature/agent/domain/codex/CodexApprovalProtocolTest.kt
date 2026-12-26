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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodexApprovalProtocolTest {
    private val label: (Int) -> String = { "label-$it" }

    @Test fun onlyProvidesTheExplanationAndKeepsTheCommandSeparate() = runBlocking {
        val manager = CodexApprovalManager(1_000)
        val reason = "允许检查 index.html 是否存在吗？"
        val request = CodexServerRequest(JsonPrimitive(7), CodexMethods.COMMAND_EXEC_APPROVAL, buildJsonObject {
            put("threadId", "worker")
            put("turnId", "turn")
            put("itemId", "internal")
            put("command", "/bin/sh -lc 'test -f index.html'")
            put("reason", reason)
            putJsonArray("commandActions") { add(JsonPrimitive("private payload")) }
        })
        val result = async(start = CoroutineStart.UNDISPATCHED) { manager.reply("s", request, false, label = label) }
        val pending = manager.pendingRequest.value!!
        assertEquals(reason, pending.detail)
        assertEquals("worker", pending.threadId)
        assertEquals("/bin/sh -lc 'test -f index.html'", pending.command)
        manager.resolve(pending.id, CodexApprovalDecision.DECLINE)
        assertEquals(request.declined(), result.await())
    }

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
            manager.reply("s", request, allowedByRule = true, label = label, sandboxFailed = true)
        }
        val pending = manager.pendingRequest.value!!
        assertTrue(pending.sandboxRetry)
        assertFalse(pending.detail.contains("pwd"))
        assertTrue(CodexApprovalDecision.ACCEPT_FOR_SESSION !in pending.decisions)
        manager.resolve(pending.id, CodexApprovalDecision.DECLINE)
        assertEquals(request.declined(), task.await())
        assertEquals(JsonPrimitive("accept"), manager.reply("s", request, allowedByRule = true, label = label)["decision"])
        val permissions = request.copy(method = CodexMethods.PERMISSIONS_APPROVAL, params = buildJsonObject {
            putJsonObject("permissions") { putJsonObject("network") { put("enabled", true) } }
        })
        val extra = async(start = CoroutineStart.UNDISPATCHED) {
            manager.reply("s", permissions, allowedByRule = true, label = label, sandboxFailed = true)
        }
        val prompt = manager.pendingRequest.value!!
        assertTrue(CodexApprovalDecision.ACCEPT_FOR_SESSION !in prompt.decisions)
        manager.resolve(prompt.id, CodexApprovalDecision.DECLINE)
        assertEquals(permissions.declined(), extra.await())
    }

    @Test fun sandboxFailureIsScopedToTheFailingThreadAndTurn() = runBlocking {
        val failures = CodexSandboxFailures()
        val manager = CodexApprovalManager(1_000)
        fun command(thread: String, turn: String, retry: Boolean = false) = CodexServerRequest(
            JsonPrimitive(7), CodexMethods.COMMAND_EXEC_APPROVAL, buildJsonObject {
                put("threadId", thread)
                put("turnId", turn)
                put("command", "/bin/sh -lc 'pwd && ls -la && git status --short --branch'")
                if (retry) put("reason", "Retry outside the Linux sandbox")
                putJsonArray("availableDecisions") {
                    add(JsonPrimitive("accept"))
                    add(buildJsonObject { putJsonObject("acceptWithExecpolicyAmendment") {} })
                    add(JsonPrimitive("cancel"))
                }
            }
        )
        val event = CodexEvent.ItemCompleted("a", buildJsonObject { put("type", "commandExecution") }, "t")
        failures.record(event, "not a git repository")
        assertFalse(failures.requiresReview(command("a", "t")))
        failures.record(event, "cannot establish app-server socket mount isolation")
        assertTrue(failures.requiresReview(command("a", "t")))
        assertFalse(failures.requiresReview(command("b", "t", retry = true)))
        for (other in listOf(command("b", "t"), command("main", "root"), command("a", "next"))) {
            assertFalse(failures.requiresReview(other))
            val reply = manager.reply("s", other, allowedByRule = true, label = label, sandboxFailed = failures.requiresReview(other))
            assertEquals(JsonPrimitive("accept"), reply["decision"])
        }
        val retry = command("a", "t", retry = true)
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            manager.reply("s", retry, allowedByRule = true, label = label, sandboxFailed = failures.requiresReview(retry))
        }
        val pending = manager.pendingRequests.value.single()
        assertEquals(setOf(CodexApprovalDecision.ACCEPT, CodexApprovalDecision.CANCEL), pending.decisions)
        manager.resolve(pending.id, CodexApprovalDecision.CANCEL)
        assertEquals(JsonPrimitive("cancel"), result.await()["decision"])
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
        val task = async(start = CoroutineStart.UNDISPATCHED) { manager.reply("s1", request, true, label = label) }
        manager.pendingRequest.value!!.submitAnswers!!.invoke(mapOf("choice" to "A"))
        val response = task.await()
        assertTrue(response["answers"].toString().contains("choice"))
    }

    @Test fun unansweredChoicesAreNeverSubmittedEvenWhenRulesAllowTheRequest() = runBlocking {
        val manager = CodexApprovalManager(1_000)
        val request = CodexServerRequest(JsonPrimitive(9), CodexMethods.USER_INPUT_REQUEST, buildJsonObject {
            putJsonArray("questions") {
                add(buildJsonObject {
                    put("id", "choice")
                    put("question", "选择")
                    putJsonArray("options") { add(buildJsonObject { put("label", "A") }) }
                })
                add(buildJsonObject { put("id", "detail"); put("question", "补充说明") })
            }
        })
        val task = async(start = CoroutineStart.UNDISPATCHED) {
            manager.reply("s", request, allowedByRule = true, label = label)
        }
        val pending = manager.pendingRequests.value.single()
        val submit = requireNotNull(pending.submitAnswers)
        submit(mapOf("choice" to "A"))
        submit(mapOf("choice" to "B", "detail" to "x"))
        submit(mapOf("choice" to "A", "detail" to "  "))
        assertEquals(pending.id, manager.pendingRequest.value?.id)
        manager.resolve(pending.id, CodexApprovalDecision.DECLINE)
        assertEquals("{}", task.await()["answers"].toString())
        assertTrue(manager.pendingRequests.value.isEmpty())
    }

    @Test fun permissionsUseRequestedScopeAndPreserveStringIds() = runBlocking {
        val manager = CodexApprovalManager(1000)
        val request = CodexServerRequest(JsonPrimitive("a7"), CodexMethods.PERMISSIONS_APPROVAL, buildJsonObject {
            putJsonObject("permissions") { putJsonObject("network") { put("enabled", true) } }
        })
        val response = async(start = CoroutineStart.UNDISPATCHED) { manager.reply("s", request, false, label = label) }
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
        val response = manager.reply("s1", request, false, label = label)
        assertEquals("{}", response["answers"].toString())
        assertTrue(manager.pendingRequest.value == null)
    }
}
