package com.aicode.feature.agent.domain.codex

import com.aicode.feature.agent.domain.permission.PermissionDecision
import com.aicode.feature.agent.domain.permission.PermissionRule
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodexPermissionRulesTest {
    @Test fun nativeReviewerNeverPreemptsHostDenyRules() {
        assertEquals(false, CodexPermissionRules.useAutoReview(false, emptyList()))
        assertEquals(true, CodexPermissionRules.useAutoReview(true, emptyList()))
        for (name in listOf("Bash", "writeFile", "editFile", "codex.fileChange")) {
            val rule = PermissionRule(name, "*", PermissionDecision.DENY)
            assertEquals(false, CodexPermissionRules.useAutoReview(true, listOf(rule)))
            assertEquals(true, CodexPermissionRules.useAutoReview(true, listOf(rule.copy(decision = PermissionDecision.ALLOW))))
        }
    }

    @Test
    fun commandRulesMatchWholeStaticCommandAndDenyWins() {
        val rules = listOf(
            com.aicode.feature.agent.domain.permission.PermissionRule.fromCompact(
                "Bash(git pull)", com.aicode.feature.agent.domain.permission.PermissionDecision.ALLOW
            ),
            com.aicode.feature.agent.domain.permission.PermissionRule.fromCompact(
                "Bash(git pull)", com.aicode.feature.agent.domain.permission.PermissionDecision.DENY
            )
        )
        assertEquals(
            com.aicode.feature.agent.domain.permission.PermissionDecision.DENY,
            CodexPermissionRules.decision(request(CodexMethods.COMMAND_EXEC_APPROVAL, "git pull origin main"), rules)
        )
        assertNull(CodexPermissionRules.decision(request(CodexMethods.COMMAND_EXEC_APPROVAL, "git push origin main"), rules))
        assertNull(CodexPermissionRules.decision(request(CodexMethods.COMMAND_EXEC_APPROVAL, "git pull $(id)"), rules))
    }

    @Test
    fun fileRulesMatchWholeToolAndDenyWins() {
        val rules = listOf(
            com.aicode.feature.agent.domain.permission.PermissionRule(
                "writeFile", "*", com.aicode.feature.agent.domain.permission.PermissionDecision.ALLOW
            )
        )
        assertEquals(
            com.aicode.feature.agent.domain.permission.PermissionDecision.ALLOW,
            CodexPermissionRules.decision(request(CodexMethods.FILE_CHANGE_APPROVAL, null), rules)
        )
    }

    private fun request(method: String, command: String?): CodexServerRequest = CodexServerRequest(
        id = JsonPrimitive("approval"),
        method = method,
        params = buildJsonObject { command?.let { put("command", it) } }
    )
}
