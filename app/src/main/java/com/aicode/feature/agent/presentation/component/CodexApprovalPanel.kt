package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppTextField
import com.aicode.feature.agent.domain.codex.CodexApprovalDecision
import com.aicode.feature.agent.domain.codex.CodexInputQuestion
import com.aicode.feature.agent.domain.codex.PendingCodexApproval

@Composable
internal fun CodexApprovalPanel(
    request: PendingCodexApproval,
    onDecision: (CodexApprovalDecision) -> Unit,
    modifier: Modifier = Modifier
) {
    key(request) {
        val answers = remember { mutableStateMapOf<String, String>() }
        Surface(
            modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(Radius.md),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(request.title, style = MaterialTheme.typography.titleSmall)
                Column(
                    Modifier.weight(1f, fill = false).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    if (request.detail.isNotBlank()) {
                        Text(request.detail, style = MaterialTheme.typography.bodySmall)
                    }
                    request.questions.forEach { question ->
                        QuestionField(question) { answers[question.id] = it }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    if (request.questions.isNotEmpty()) {
                        AgentActionButton("跳过", { onDecision(CodexApprovalDecision.DECLINE) })
                        AgentActionButton("提交回答", { request.submitAnswers?.invoke(answers.toMap()) },
                            enabled = request.questions.all { it.accepts(answers[it.id]) })
                    } else {
                        fun allowed(decision: CodexApprovalDecision) = decision in request.decisions
                        if (allowed(CodexApprovalDecision.DECLINE)) {
                            AgentActionButton("拒绝", { onDecision(CodexApprovalDecision.DECLINE) })
                        } else if (allowed(CodexApprovalDecision.CANCEL)) {
                            AgentActionButton("取消", { onDecision(CodexApprovalDecision.CANCEL) })
                        }
                        if (allowed(CodexApprovalDecision.ACCEPT_FOR_SESSION)) {
                            AgentActionButton("本会话允许", { onDecision(CodexApprovalDecision.ACCEPT_FOR_SESSION) })
                        }
                        if (allowed(CodexApprovalDecision.ACCEPT)) {
                            AgentActionButton("允许", { onDecision(CodexApprovalDecision.ACCEPT) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuestionField(question: CodexInputQuestion, onAnswer: (String) -> Unit) {
    var selected by remember { mutableIntStateOf(-1) }
    var text by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth()) {
        if (question.header.isNotBlank()) {
            Text(question.header, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Text(question.question, style = MaterialTheme.typography.bodyMedium)
        val options = question.options
        val other = question.isOther && options.isNotEmpty()
        repeat(options.size + if (other) 1 else 0) { index ->
            val option = options.getOrNull(index)
            Row(
                Modifier.fillMaxWidth().selectable(selected == index, role = Role.RadioButton) {
                    selected = index
                    onAnswer(option?.label ?: text)
                }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected == index, onClick = null)
                Column(Modifier.padding(start = Spacing.sm)) {
                    Text(option?.label ?: "其他", style = MaterialTheme.typography.bodyMedium)
                    if (!option?.description.isNullOrBlank()) {
                        Text(option.description, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (options.isEmpty() || (other && selected == options.size)) {
            AppTextField(value = text, onValueChange = { text = it; onAnswer(it) },
                placeholder = "输入回答", singleLine = question.isSecret,
                keyboardOptions = if (question.isSecret) KeyboardOptions(keyboardType = KeyboardType.Password)
                    else KeyboardOptions.Default,
                visualTransformation = if (question.isSecret) PasswordVisualTransformation() else VisualTransformation.None)
        }
    }
}
