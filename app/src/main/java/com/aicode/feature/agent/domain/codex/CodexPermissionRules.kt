package com.aicode.feature.agent.domain.codex

import com.aicode.feature.agent.domain.permission.PermissionDecision
import com.aicode.feature.agent.domain.permission.PermissionRule
import com.aicode.feature.agent.domain.permission.ShellCommandParser
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object CodexPermissionRules {
    // 原生审核发生在客户端收到请求之前；有本地禁止规则时必须保留客户端裁决权。
    fun useAutoReview(enabled: Boolean, rules: List<PermissionRule>) = enabled && rules.none {
        it.decision == PermissionDecision.DENY && it.toolName.lowercase() in setOf("bash", "writefile", "editfile", "codex.filechange")
    }

    fun decision(request: CodexServerRequest, rules: List<PermissionRule>): PermissionDecision? {
        return when (request.method) {
            CodexMethods.COMMAND_EXEC_APPROVAL, "execCommandApproval" ->
                command(request.params)?.let { commandDecision(it, rules) }
            CodexMethods.FILE_CHANGE_APPROVAL, "applyPatchApproval" -> fileChangeDecision(rules)
            else -> null
        }
    }

    private fun commandDecision(command: String, rules: List<PermissionRule>): PermissionDecision? {
        val analysis = ShellCommandParser.analyze(command)
        if (!analysis.analyzable || analysis.segments.isEmpty()) return null
        val matching = rules.filter { rule ->
            rule.toolName.equals("Bash", ignoreCase = true) &&
                analysis.segments.all { segment -> ShellCommandParser.matches(rule.pattern, segment) }
        }
        return when {
            matching.any { it.decision == PermissionDecision.DENY } -> PermissionDecision.DENY
            matching.any { it.decision == PermissionDecision.ALLOW } -> PermissionDecision.ALLOW
            else -> null
        }
    }

    private fun fileChangeDecision(rules: List<PermissionRule>): PermissionDecision? {
        val matching = rules.filter { rule ->
            rule.pattern == PermissionRule.WHOLE_TOOL &&
                rule.toolName.lowercase() in setOf("writefile", "editfile", "codex.filechange")
        }
        return when {
            matching.any { it.decision == PermissionDecision.DENY } -> PermissionDecision.DENY
            matching.any { it.decision == PermissionDecision.ALLOW } -> PermissionDecision.ALLOW
            else -> null
        }
    }

    private fun command(params: JsonObject): String? = when (val value = params["command"] ?: params["cmd"]) {
        is JsonPrimitive -> value.takeIf { it.isString }?.content
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.takeIf { item -> item.isString }?.content }
            .takeIf { it.isNotEmpty() }?.joinToString(" ")
        else -> null
    }
}
