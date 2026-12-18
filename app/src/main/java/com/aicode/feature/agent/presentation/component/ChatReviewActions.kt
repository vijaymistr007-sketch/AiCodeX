package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

private enum class DraftAction(val title: String, val field: String, val prefix: String) {
    BRANCH("对比分支", "基准分支", "/review branch"),
    COMMIT("指定提交", "提交 ID", "/review commit"),
    CUSTOM("自定义审查", "审查说明", "/review"),
    PLAN("计划模式", "计划任务", "/plan")
}

@Composable
internal fun ChatReviewActions(onDraft: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<DraftAction?>(null) }
    Row {
        Box {
            TextButton(onClick = { expanded = true }) { Text("代码审查 ▾") }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(text = { Text("未提交更改") }, onClick = {
                    expanded = false
                    onDraft("/review ")
                })
                for (action in listOf(DraftAction.BRANCH, DraftAction.COMMIT, DraftAction.CUSTOM)) {
                    DropdownMenuItem(text = { Text(action.title) }, onClick = {
                        expanded = false
                        selected = action
                    })
                }
            }
        }
        TextButton(onClick = { selected = DraftAction.PLAN }) { Text("计划模式") }
    }

    val action = selected ?: return
    var input by remember(action) { mutableStateOf("") }
    val value = input.trim()
    val single = action == DraftAction.BRANCH || action == DraftAction.COMMIT
    val valid = value.isNotEmpty() && (!single || value.none { it.isWhitespace() })
    val argument = if (action == DraftAction.CUSTOM && value.substringBefore(' ') in listOf("branch", "commit")) {
        "请审查：$value"
    } else value
    AlertDialog(
        onDismissRequest = { selected = null },
        title = { Text(action.title) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(action.field) },
                singleLine = single,
                maxLines = if (single) 1 else 5,
                isError = value.isNotEmpty() && !valid
            )
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                selected = null
                onDraft("${action.prefix} $argument")
            }) { Text("填入输入框") }
        },
        dismissButton = { TextButton(onClick = { selected = null }) { Text("取消") } }
    )
}
