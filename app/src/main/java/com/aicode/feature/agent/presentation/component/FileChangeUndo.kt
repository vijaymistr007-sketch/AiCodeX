package com.aicode.feature.agent.presentation.component

import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.aicode.feature.agent.presentation.AIAgentViewModel
import com.aicode.feature.agent.presentation.AgentUIMessage
import com.aicode.feature.agent.presentation.MessageRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.runtime.key

internal data class FileUndoAction(
    val toolId: String,
    val path: String,
    val restore: suspend () -> Boolean
)

internal val LocalFileUndo = compositionLocalOf<List<FileUndoAction>?> { null }

internal fun fileUndoAction(
    messages: List<AgentUIMessage>,
    sessionId: String,
    viewModel: AIAgentViewModel
): List<FileUndoAction>? {
    val index = messages.indexOfLast { it.role == MessageRole.USER }
    if (index < 0) return null
    val turnId = messages[index].id
    return viewModel.undoTargets(sessionId, turnId).map { (path, id) ->
        FileUndoAction(id, path) { viewModel.undoFile(sessionId, turnId, path) }
    }
}

@Composable
internal fun FileChangeUndo(message: AgentUIMessage) {
    for (action in LocalFileUndo.current.orEmpty()) {
        if (action.toolId == message.id) key(action.path) { UndoButton(message, action) }
    }
}

@Composable
private fun UndoButton(message: AgentUIMessage, action: FileUndoAction) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var confirm by remember(message.id) { mutableStateOf(false) }
    var running by remember(message.id) { mutableStateOf(false) }
    var done by remember(message.id) { mutableStateOf(false) }
    TextButton(enabled = !running && !done, onClick = { confirm = true }) {
        Text(if (done) "已撤销" else if (running) "正在撤销…" else "撤销修改 · ${action.path}")
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("撤销此文件修改？") },
        text = { Text("${action.path}\n\n恢复到本轮修改前，保留聊天记录。文件有后续改动时将停止撤销。") },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                running = true
                scope.launch {
                    try {
                        done = action.restore()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        done = false
                    } finally {
                        running = false
                    }
                    val result = if (done) "已撤销文件修改" else "无法撤销，请检查文件版本和会话状态"
                    Toast.makeText(context, result, Toast.LENGTH_LONG).show()
                }
            }) { Text("撤销") }
        }
    )
}
