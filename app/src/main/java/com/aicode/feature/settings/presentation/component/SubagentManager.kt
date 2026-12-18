package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.presentation.CodexExtensionsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val roleTemplates = listOf(
    "代码审查" to AgentDraft("reviewer", "检查改动中的逻辑错误和回归风险", "先阅读变更与关联调用方。按严重程度列出可复现的问题，给出文件、行号、触发条件及修复建议。没有发现时说明检查范围与测试缺口。不要修改文件。", sandbox = "read-only"),
    "项目探索" to AgentDraft("navigator", "梳理模块、入口与调用链", "从用户指定的功能出发，定位入口、状态来源和关键依赖。用文件路径和函数名列出调用顺序，区分已确认的事实和推测。不要修改文件。", sandbox = "read-only"),
    "功能开发" to AgentDraft("builder", "实现指定功能并验证改动", "先核对需求与项目约定，只修改分配范围内的文件。保留他人的改动。运行相关测试，汇报变更、验证结果和未解决的问题。不要提交或推送。", sandbox = "workspace-write"),
    "测试维护" to AgentDraft("test_writer", "补充边界用例与回归测试", "先阅读现有测试，覆盖正常路径、边界值和失败分支。仅修改测试文件。运行目标用例并报告失败原因，不要为通过测试而放宽断言。", sandbox = "workspace-write")
)

@Composable
internal fun SubagentManager(model: CodexExtensionsViewModel) {
    val repo = model.repository
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var names by remember { mutableStateOf<List<String>?>(null) }
    var draft by remember { mutableStateOf<AgentDraft?>(null) }
    var existing by remember { mutableStateOf(false) }
    var raw by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { action() } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = model.failureMessage(e, "操作失败，请检查角色名称、配置大小和容器状态。") }
            finally { busy = false }
        }
    }
    fun refresh() = run { names = repo.names(false) }
    fun open(value: AgentDraft?, edit: Boolean = false, original: String? = null) {
        existing = edit
        raw = original
        draft = value
        error = null
    }
    fun save(value: AgentDraft) {
        if (!existing && value.name in names.orEmpty()) { error = "这个角色名已存在，请换一个名称。"; return }
        run {
            repo.save(raw ?: value.toToml(), value.name, false, !existing)
            names = (names.orEmpty() + value.name).distinct().sorted()
            open(null)
        }
    }
    LaunchedEffect(Unit) { refresh() }
    val current = draft
    val scroll = key(current?.name) { rememberScrollState() }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (current != null) {
            if (raw == null) {
                SubagentEditor(current, existing, busy, error, { open(null) }, ::save)
            } else {
                Text("${current.name} · 高级配置", style = MaterialTheme.typography.titleMedium)
                Text("此文件包含自定义格式或字段，请保留需要的 TOML 设置。")
                AppTextField(raw.orEmpty(), { raw = it }, singleLine = false, minLines = 10, maxLines = 22, enabled = !busy)
                error?.let { Text(it, color = colors.error) }
                Row {
                    TextButton(onClick = { open(null) }, enabled = !busy) { Text("取消") }
                    Button(onClick = { save(current) }, enabled = !busy && !raw.isNullOrBlank()) { Text("保存原文") }
                }
            }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("我的角色", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = ::refresh, enabled = !busy) { Text("刷新") }
            Button(onClick = { open(AgentDraft()) }, enabled = !busy) { Text("新建角色") }
        }
        error?.let { Text(it, color = colors.error) }
        SettingsGroup {
            Column(Modifier.fillMaxWidth().padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                if (names?.isEmpty() == true) Text("还没有自定义角色，请从下方模板开始。")
                names.orEmpty().forEach { name ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(enabled = !busy, onClick = {
                            run {
                                val source = repo.read(name, false)
                                val parsed = AgentDraft.parse(source)?.takeIf { it.name == name }
                                open(parsed ?: AgentDraft(name = name), true, if (parsed == null) source else null)
                            }
                        }) { Text("编辑") }
                        TextButton(enabled = !busy, onClick = { pending = name }) { Text("删除", color = colors.error) }
                    }
                    OutlinedButton(onClick = {
                        val example = "请使用 $name 子代理处理以下任务，并汇总结果。"
                        context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText(name, example))
                        android.widget.Toast.makeText(context, "已复制调用示例", android.widget.Toast.LENGTH_SHORT).show()
                    }) { Text("复制调用示例") }
                }
                Text("保存后，在新会话中按角色名委派任务。由 Codex 决定是否调用。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Text("角色模板", style = MaterialTheme.typography.titleMedium)
        roleTemplates.forEach { (title, role) ->
            SettingsGroup {
                Row(Modifier.fillMaxWidth().padding(Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Text(role.description, style = MaterialTheme.typography.bodyMedium)
                        Text(if (role.sandbox == "read-only") "只读" else "工作区可写", color = colors.primary, style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(enabled = !busy, onClick = { open(role) }) { Text("使用模板") }
                }
            }
        }
    }
    pending?.let { name ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("删除角色？") },
            text = { Text("将删除 $name.toml，无法撤销。") }, confirmButton = {
                TextButton(onClick = { pending = null; run { repo.delete(name, false); names = names.orEmpty() - name } }) { Text("删除", color = colors.error) }
            }, dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } })
    }
}
