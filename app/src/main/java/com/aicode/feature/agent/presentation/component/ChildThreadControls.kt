package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import com.aicode.feature.agent.domain.codex.CodexBackend
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ChildThreadEntryPoint {
    fun codexBackend(): CodexBackend
}

private data class ChildState(val label: String, val turn: String?, val acceptsInput: Boolean)
private enum class ChildAction(val title: String) { Steer("追加指令"), Interrupt("中断回合") }

private suspend fun CodexBackend.readChild(owner: CodexBackend.CompactTarget, id: String): ChildState {
    check(owner == compactTarget.value && owner.threadId.isNotBlank() && id.isNotBlank() && id != owner.threadId)
    val thread = extensionRequest("thread/read", buildJsonObject {
        put("threadId", id)
        put("includeTurns", true)
    }).getValue("thread").jsonObject
    if (thread["id"] != JsonPrimitive(id) || thread["parentThreadId"] != JsonPrimitive(owner.threadId)) {
        return ChildState("无法确认是当前会话的直属子线程", null, false)
    }
    val status = thread.getValue("status").jsonObject.getValue("type").jsonPrimitive.content
    val label = when (status) {
        "active" -> "运行中"
        "idle" -> "空闲"
        "notLoaded" -> "未加载"
        "systemError" -> "系统错误"
        else -> "未知状态"
    }
    if (status != "active") return ChildState(label, null, false)
    val turns = thread.getValue("turns").jsonArray
    val active = turns.singleOrNull { it.jsonObject["status"] == JsonPrimitive("inProgress") }
    val turn = active?.jsonObject?.get("id") as? JsonPrimitive
    if (turn == null || !turn.isString || turn.content.isBlank()) return ChildState("无法确定运行回合", null, false)
    val accepts = thread["canAcceptDirectInput"] == JsonPrimitive(true)
    return ChildState(if (accepts) label else "运行中，仅可中断", turn.content, accepts)
}

@Composable
internal fun ChildThreadControls(id: String) {
    if (LocalInspectionMode.current) return
    val app = LocalContext.current.applicationContext
    val backend = remember(app) {
        EntryPointAccessors.fromApplication(app, ChildThreadEntryPoint::class.java).codexBackend()
    }
    val target by backend.compactTarget.collectAsState()
    val owner = target ?: return
    if (id.isBlank() || id == owner.threadId || owner.threadId.isBlank()) return
    key(owner, id) { ChildActions(backend, owner, id) }
}

@Composable
private fun ChildActions(backend: CodexBackend, owner: CodexBackend.CompactTarget, id: String) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ChildState?>(null) }
    var pending by remember { mutableStateOf<ChildAction?>(null) }
    var draft by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun request(action: ChildAction?) {
        if (busy) return
        val expected = state?.turn
        val text = draft.trim()
        busy = true
        pending = null
        state = null
        notice = ""
        scope.launch {
            try {
                val live = backend.readChild(owner, id)
                if (action == null) {
                    state = live
                } else if (expected == null || expected != live.turn || backend.compactTarget.value != owner ||
                    (action == ChildAction.Steer && (!live.acceptsInput || text.isEmpty()))
                ) {
                    notice = "会话、回合或权限已变化，操作已取消"
                } else {
                    when (action) {
                        ChildAction.Interrupt -> backend.extensionRequest("turn/interrupt", buildJsonObject {
                            put("threadId", id)
                            put("turnId", expected)
                        })
                        ChildAction.Steer -> backend.extensionRequest("turn/steer", buildJsonObject {
                            put("threadId", id)
                            put("expectedTurnId", expected)
                            putJsonArray("input") {
                                addJsonObject {
                                    put("type", "text")
                                    put("text", text)
                                    putJsonArray("text_elements") {}
                                }
                            }
                        })
                    }
                    draft = ""
                    notice = "${action.title}请求已提交，请刷新状态"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = if (action == null) "读取失败，请重试" else "未确认操作结果，请先刷新状态"
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.padding(horizontal = 8.dp)) {
        Row {
            TextButton(enabled = !busy, onClick = { request(null) }) { Text(if (busy) "处理中…" else "刷新状态") }
            if (state?.turn != null) {
                if (state?.acceptsInput == true) {
                    TextButton(onClick = { pending = ChildAction.Steer }) { Text("追加指令") }
                }
                TextButton(onClick = { pending = ChildAction.Interrupt }) {
                    Text("中断回合", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        val result = state?.let { "最新状态 · ${it.label}" } ?: notice
        if (result.isNotEmpty()) Text(result, Modifier.padding(4.dp), style = MaterialTheme.typography.bodySmall)
    }
    pending?.let { action ->
        val interrupt = action == ChildAction.Interrupt
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(action.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("子线程 $id\n回合 ${state?.turn}")
                    if (interrupt) {
                        Text("将停止该子线程的当前回合，已经执行的修改会保留。")
                    } else {
                        OutlinedTextField(value = draft, onValueChange = { draft = it }, maxLines = 5,
                            label = { Text("发送给该子线程的指令") })
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = interrupt || draft.isNotBlank(), onClick = { request(action) }) {
                    if (interrupt) Text("确认中断", color = MaterialTheme.colorScheme.error) else Text("确认发送")
                }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } }
        )
    }
}
