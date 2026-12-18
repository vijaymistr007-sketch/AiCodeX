package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppTextField

private val roleName = Regex("[A-Za-z0-9_][A-Za-z0-9_-]{0,127}")
private val effortChoices = listOf("", "low", "medium", "high", "xhigh")
private val sandboxChoices = listOf("", "read-only", "workspace-write")

@Composable
internal fun SubagentEditor(
    initial: AgentDraft,
    existing: Boolean,
    busy: Boolean,
    error: String?,
    onCancel: () -> Unit,
    onSave: (AgentDraft) -> Unit
) {
    var name by rememberSaveable(initial, existing) { mutableStateOf(initial.name) }
    var description by rememberSaveable(initial, existing) { mutableStateOf(initial.description) }
    var instructions by rememberSaveable(initial, existing) { mutableStateOf(initial.instructions) }
    var model by rememberSaveable(initial, existing) { mutableStateOf(initial.model) }
    var effort by rememberSaveable(initial, existing) { mutableStateOf(initial.effort) }
    var sandbox by rememberSaveable(initial, existing) { mutableStateOf(initial.sandbox) }
    val validation = when {
        !existing && !roleName.matches(name.trim()) -> "名称限 1–128 个英文字母、数字、下划线或短横线，不能以短横线开头"
        description.isBlank() -> "请填写职责"
        instructions.isBlank() -> "请填写详细指令"
        model.trim().any { it.isWhitespace() } -> "模型 ID 中不能包含空白字符"
        sandbox !in sandboxChoices -> "请选择有效的沙箱模式"
        else -> null
    }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    SettingsGroup {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(if (existing) "编辑角色" else "新建角色", style = type.titleSmall, color = colors.primary)
            AppTextField(
                value = if (existing) initial.name else name,
                onValueChange = { name = it },
                label = if (existing) "名称（不可修改）" else "名称",
                readOnly = existing, enabled = !busy
            )
            AppTextField(
                value = description, onValueChange = { description = it }, label = "职责",
                singleLine = false, minLines = 2, maxLines = 5, enabled = !busy
            )
            AppTextField(
                value = instructions, onValueChange = { instructions = it }, label = "详细指令",
                singleLine = false, minLines = 6, maxLines = 20, enabled = !busy
            )
            AppTextField(
                value = model, onValueChange = { model = it }, label = "模型 ID（可选）",
                placeholder = "留空继承", enabled = !busy
            )
            SubagentChoice("思考档位", effort, effortChoices, !busy) { effort = it }
            SubagentChoice("沙箱", sandbox, sandboxChoices, !busy) { sandbox = it }
            if (validation != null) Text(validation, style = type.bodySmall, color = colors.error)
            if (!error.isNullOrBlank()) Text(error, style = type.bodySmall, color = colors.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedButton(onClick = onCancel, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("取消")
                }
                Button(
                    onClick = {
                        onSave(initial.copy(
                            name = if (existing) initial.name else name.trim(),
                            description = description.trim(),
                            instructions = instructions,
                            model = model.trim(),
                            effort = effort,
                            sandbox = sandbox
                        ))
                    },
                    enabled = !busy && validation == null,
                    modifier = Modifier.weight(1f)
                ) { Text(if (busy) "保存中…" else "保存") }
            }
        }
    }
}

@Composable
private fun SubagentChoice(
    label: String,
    value: String,
    choices: List<String>,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    var expanded by remember(enabled, value) { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text("$label · ${value.ifEmpty { "继承" }} ▾")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(choice.ifEmpty { "继承" }) },
                    onClick = {
                        expanded = false
                        onSelect(choice)
                    }
                )
            }
        }
    }
}
