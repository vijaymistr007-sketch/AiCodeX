package com.aicode.feature.plugin.presentation.drawer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.feature.agent.domain.container.BackendExecutionContext
import com.aicode.feature.agent.domain.container.ExecutionBackendRegistry
import com.aicode.feature.workspace.data.repository.WorkspaceRepository
import com.aicode.feature.workspace.domain.FileAccessProvider
import com.aicode.feature.workspace.domain.WorkspacePathMapper
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

private const val MAX_BYTES = 512 * 1024L

@HiltViewModel
internal class ProjectInstructionsViewModel @Inject constructor(
    val projects: WorkspaceRepository,
    val registry: ExecutionBackendRegistry,
    val files: FileAccessProvider
) : ViewModel()

internal data class InstructionsSnapshot(val target: String, val content: String?)

internal fun FileAccessProvider.transferInstructions(
    expectedRoot: String,
    backendId: String,
    baseline: InstructionsSnapshot? = null,
    text: String? = null
): InstructionsSnapshot {
    val root = when (backendId) {
        ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID,
        ExecutionBackendRegistry.BUILTIN_REMOTE_SSH_ID -> WorkspacePathMapper.CONTAINER_ROOT
        else -> {
            check(!WorkspacePathMapper.isLocalFolderContainerPath(expectedRoot)) { "项目路径不匹配。" }
            expectedRoot
        }
    }
    check(expectedRoot.isNotBlank() && isDirectory(root)) { "项目目录不可用。" }
    val path = "${root.trimEnd('/')}/AGENTS.md"
    val target = resolvePath(path, followFinalLink = false)
    check(target == "${expectedRoot.trimEnd('/')}/AGENTS.md") { "项目路径不匹配，请重新打开。" }
    val current = snapshot(path, target)
    if (text != null) {
        check(current == baseline) { "文件已在外部更改，请复制草稿后重新打开。" }
        check(text.encodeToByteArray().size <= MAX_BYTES) { "内容超过 512 KiB。" }
        writeFile(path, text, overwrite = current.content != null)
    }
    return current
}

private fun FileAccessProvider.snapshot(path: String, target: String): InstructionsSnapshot {
    check(resolvePath(path) == target) { "为保护链接目标，不能编辑符号链接。" }
    if (!exists(path)) return InstructionsSnapshot(target, null)
    check(isFile(path)) { "AGENTS.md 不是普通文件。" }
    val bytes = readBytes(path, MAX_BYTES + 1)
    check(bytes.size <= MAX_BYTES) { "文件超过 512 KiB，请使用文件编辑器。" }
    return InstructionsSnapshot(target, bytes.decodeToString(throwOnInvalidSequence = true))
}

@Composable
internal fun ProjectInstructions(workspacePath: String, onDismiss: () -> Unit) {
    val vm: ProjectInstructionsViewModel = hiltViewModel()
    val root = remember { workspacePath }
    val path = "${root.trimEnd('/')}/AGENTS.md"
    val project by vm.projects.current.collectAsStateWithLifecycle()
    val backend = remember { vm.registry.currentBackend() }
    val binding = remember(backend, project) { BackendExecutionContext.bind(backend, project) }
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<InstructionsSnapshot?>(null) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    val dirty = draft != original?.content.orEmpty()
    val close = { if (!busy && dirty) discard = true else if (original == null || !busy) onDismiss() }

    suspend fun transfer(save: Boolean) {
        busy = true
        failure = null
        val baseline = original
        val text = draft
        try {
            val currentProject = requireNotNull(project) { "项目路径不匹配，请重新打开。" }
            val result = withContext(Dispatchers.IO + binding) {
                check(root.isNotBlank() && currentProject.path == root && workspacePath == root) {
                    "项目路径不匹配，请重新打开。"
                }
                var loaded: InstructionsSnapshot? = null
                var last: Throwable? = null
                for (attempt in 0..2) {
                    try {
                        check(vm.projects.withCurrentWorkspace(currentProject.ref) {
                            val active = vm.projects.current.value
                            check(active?.path == root && active.available) { "工作区已变化，请重新打开。" }
                            loaded = vm.files.transferInstructions(root, backend.id, baseline, if (save) text else null)
                            true
                        }) { "项目已切换，请重新打开。" }
                        break
                    } catch (e: Throwable) {
                        if (e is CancellationException) throw e
                        last = e
                        if (attempt < 2) delay(250L)
                    }
                }
                if (loaded == null) throw requireNotNull(last)
                checkNotNull(loaded)
            }
            if (save) onDismiss() else {
                original = result
                draft = result.content.orEmpty()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = (if (save) "保存失败" else "读取失败") + " · " + (e.message ?: "请检查连接和权限")
        } finally {
            busy = false
        }
    }

    LaunchedEffect(project, backend, root) {
        if (project != null) transfer(false)
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("项目指令") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(path, style = MaterialTheme.typography.bodySmall)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (original != null) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.fillMaxWidth(),
                        readOnly = busy,
                        minLines = 6,
                        maxLines = 14,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        placeholder = { Text("填写项目约定、构建命令或测试要求") }
                    )
                }
            }
        },
        confirmButton = {
            val save = original != null
            TextButton(
                enabled = !busy && (!save || dirty && workspacePath == root),
                onClick = { if (!busy) scope.launch { transfer(save) } }
            ) { Text(if (!save && !busy) "重试" else if (save && original?.content == null) "创建" else "保存") }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy || original == null) { Text("取消") } }
    )
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("放弃未保存的修改？") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("放弃") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("继续编辑") } }
    )
}
