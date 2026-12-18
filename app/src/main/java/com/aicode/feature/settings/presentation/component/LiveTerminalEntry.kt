package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.core.theme.Spacing
import com.aicode.feature.settings.presentation.LiveTerminalViewModel

@Composable
internal fun LiveTerminalEntry(model: LiveTerminalViewModel = hiltViewModel()) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("实时终端") }
    if (!open) return
    val state by model.state.collectAsStateWithLifecycle()
    val output by model.output.collectAsStateWithLifecycle()
    var cwd by remember { mutableStateOf("/root") }
    var input by remember { mutableStateOf("") }
    var wide by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    val dismiss = { if (state.running) confirm = true else open = false }
    DisposableEffect(model) { onDispose { model.stop() } }
    fun send(value: String) { full = !model.write(value) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(Spacing.sm), shape = MaterialTheme.shapes.large) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text("实时终端 · /bin/sh", style = MaterialTheme.typography.titleLarge)
                Text("独立 PTY · 命令直接在所选容器执行，不受 Codex 沙箱限制。关闭会终止进程。", style = MaterialTheme.typography.bodySmall)
                Text(state.status)
                if (!state.running) {
                    OutlinedTextField(cwd, { cwd = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("容器绝对路径") })
                }
                val scroll = rememberScrollState()
                LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                    Box(Modifier.fillMaxWidth().height(210.dp).verticalScroll(scroll).padding(Spacing.sm)) {
                        SelectionContainer {
                            Text(output.ifEmpty { "等待输出…" }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (state.ready) {
                    OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("标准输入") })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { send("\u0003") }) { Text("Ctrl+C") }
                        TextButton(onClick = { send("\u0004") }) { Text("Ctrl+D") }
                        TextButton(onClick = { send(input); if (!full) input = "" }, enabled = input.isNotEmpty()) { Text("发送") }
                        Button(onClick = { send(input + "\r"); if (!full) input = "" }) { Text("回车") }
                    }
                    if (full) Text("输入队列已满，请重试", color = MaterialTheme.colorScheme.error)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = !state.running || state.ready, onClick = {
                        full = state.ready && !model.resize(if (wide) 24 else 36, if (wide) 80 else 120)
                        if (!full) wide = !wide
                    }) { Text(if (wide) "120 × 36" else "80 × 24") }
                    TextButton(onClick = dismiss) { Text("关闭") }
                    if (state.running) {
                        TextButton(onClick = { model.stop() }) { Text("终止", color = MaterialTheme.colorScheme.error) }
                    } else {
                        Button(enabled = cwd.startsWith('/'), onClick = {
                            full = false
                            input = ""
                            model.start(cwd, if (wide) 36 else 24, if (wide) 120 else 80)
                        }) { Text("启动") }
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("终止实时终端并关闭？") },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } }
    )
}
