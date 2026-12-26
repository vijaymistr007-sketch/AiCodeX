package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.aicode.R
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppTextField
import com.aicode.feature.agent.domain.codex.CodexApprovalDecision
import com.aicode.feature.agent.domain.codex.CodexInputQuestion
import com.aicode.feature.agent.domain.codex.PendingCodexApproval

@Composable
internal fun CodexQuestionDialog(
    request: PendingCodexApproval,
    member: String?,
    onDecision: (CodexApprovalDecision) -> Unit
) {
    key(request.id) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                securePolicy = if (request.questions.any { it.isSecret }) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit
            )
        ) {
            CodexApprovalPanel(
                request = request,
                onDecision = onDecision,
                member = member,
                modifier = Modifier.widthIn(max = 560.dp).imePadding()
            )
        }
    }
}

@Composable
internal fun CodexApprovalPanel(
    request: PendingCodexApproval,
    onDecision: (CodexApprovalDecision) -> Unit,
    modifier: Modifier = Modifier,
    member: String? = null
) {
    key(request) {
        var inspect by remember { mutableStateOf(false) }
        val answers = remember { mutableStateMapOf<String, String>() }
        Surface(
            modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(Radius.mdLarge),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull(member, request.title).joinToString(" · "), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall)
                    if (request.command != null) {
                        Text(stringResource(if (inspect) R.string.common_collapse_action else R.string.cx_approval_inspect),
                            Modifier.clickable(role = Role.Button) { inspect = !inspect }.padding(Spacing.sm),
                            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                    }
                }
                Column(
                    Modifier.weight(1f, fill = false).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    if (request.detail.isNotBlank()) {
                        Text(request.detail, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (request.sandboxRetry) {
                        Text(stringResource(R.string.cx_approval_sandbox_retry), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                    if (inspect && request.command != null) {
                        Text(request.command, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                    request.questions.forEach { question ->
                        key(question.id) { QuestionField(question) { answers[question.id] = it } }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    if (request.questions.isNotEmpty()) {
                        AgentActionButton(stringResource(R.string.cx_approval_skip), { onDecision(CodexApprovalDecision.DECLINE) })
                        AgentActionButton(stringResource(R.string.cx_approval_submit), { request.submitAnswers?.invoke(answers.toMap()) },
                            enabled = request.questions.all { it.accepts(answers[it.id]) }, tone = AgentActionTone.Success)
                    } else {
                        fun allowed(decision: CodexApprovalDecision) = decision in request.decisions
                        if (allowed(CodexApprovalDecision.DECLINE)) {
                            AgentActionButton(stringResource(R.string.chat_perm_deny), { onDecision(CodexApprovalDecision.DECLINE) },
                                modifier = Modifier.widthIn(min = 72.dp))
                        } else if (allowed(CodexApprovalDecision.CANCEL)) {
                            AgentActionButton(stringResource(R.string.common_cancel), { onDecision(CodexApprovalDecision.CANCEL) },
                                modifier = Modifier.widthIn(min = 72.dp))
                        }
                        if (allowed(CodexApprovalDecision.ACCEPT_FOR_SESSION)) {
                            AgentActionButton(stringResource(R.string.cx_approval_session), { onDecision(CodexApprovalDecision.ACCEPT_FOR_SESSION) })
                        }
                        if (allowed(CodexApprovalDecision.ACCEPT)) {
                            AgentActionButton(stringResource(R.string.cx_approval_once), { onDecision(CodexApprovalDecision.ACCEPT) },
                                modifier = Modifier.widthIn(min = 96.dp), tone = AgentActionTone.Success)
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
                    Text(option?.label ?: stringResource(R.string.common_other), style = MaterialTheme.typography.bodyMedium)
                    if (!option?.description.isNullOrBlank()) {
                        Text(option.description, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (options.isEmpty() || (other && selected == options.size)) {
            AppTextField(value = text, onValueChange = { text = it; onAnswer(it) },
                placeholder = stringResource(R.string.cx_approval_input), singleLine = question.isSecret,
                keyboardOptions = if (question.isSecret) KeyboardOptions(keyboardType = KeyboardType.Password)
                    else KeyboardOptions.Default,
                visualTransformation = if (question.isSecret) PasswordVisualTransformation() else VisualTransformation.None)
        }
    }
}
