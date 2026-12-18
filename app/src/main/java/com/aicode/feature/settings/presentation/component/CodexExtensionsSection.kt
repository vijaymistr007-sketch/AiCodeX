package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.presentation.CodexExtensionsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
private fun McpServers(model: CodexExtensionsViewModel) {
    val repo = model.repository
    val scope = rememberCoroutineScope()
    var names by remember { mutableStateOf<List<String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }

    fun dismiss() {
        adding = false
        removing = null
        error = null
    }
    fun update(name: String? = null, spec: String? = null) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                if (name != null) {
                    repo.server(name, spec)
                    dismiss()
                }
                names = null
                names = repo.servers()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = model.failureMessage(e, when {
                    adding -> "添加失败，请检查输入后重试。"
                    removing != null -> "删除失败，请重试。"
                    else -> "无法加载服务器列表。"
                })
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { update() }
    val servers = names
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("MCP 服务器", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { update() }, enabled = !busy) { Text(stringResource(R.string.common_refresh)) }
            Button(onClick = { adding = true }, enabled = !busy && servers != null) {
                Text(stringResource(R.string.common_add))
            }
        }
        SettingsGroup {
            if (servers.isNullOrEmpty()) {
                Column(Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    when {
                        servers != null -> {
                            Text("尚未添加 MCP 服务器", style = MaterialTheme.typography.titleMedium)
                            Text("点按“添加”，连接 HTTP 服务或启动本地 stdio 进程。", color = colors.onSurfaceVariant)
                        }
                        error != null -> {
                            Text(error.orEmpty(), color = colors.error)
                            TextButton(onClick = { update() }) { Text("重试") }
                        }
                        else -> {
                            Text("正在加载服务器列表…", color = colors.onSurfaceVariant)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            } else {
                servers.forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                    SettingsRow(title = item, enabled = !busy, onClick = null, trailing = {
                        TextButton(onClick = { removing = item }, enabled = !busy) {
                            Text(stringResource(R.string.common_delete), color = colors.error)
                        }
                    })
                }
            }
        }
        NativeExtensions(mcp = true)
    }
    if (adding) McpAddDialog(model, servers.orEmpty(), busy, error, ::dismiss) { name, spec -> update(name, spec) }
    removing?.let { item ->
        AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text("删除 MCP 服务器？") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("将移除“$item”的配置。要再次使用，需要重新添加。")
                    error?.let { Text(it, color = colors.error) }
                }
            }, confirmButton = {
                TextButton(enabled = !busy, onClick = { update(item) }) {
                    Text(if (busy) "正在删除…" else "确认删除", color = colors.error)
                }
            }, dismissButton = {
                TextButton(enabled = !busy, onClick = ::dismiss) { Text(stringResource(R.string.common_cancel)) }
            })
    }
}

@Composable
private fun McpAddDialog(
    model: CodexExtensionsViewModel, names: List<String>, busy: Boolean, error: String?,
    dismiss: () -> Unit, submit: (String, String) -> Unit
) {
    var http by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var args by remember { mutableStateOf("") }
    val nameError = when {
        name in names -> "该名称已被使用"
        name.isNotEmpty() && !model.repository.valid(name) -> "限 128 个英文字母、数字、下划线或连字符，不能以连字符开头"
        else -> null
    }
    val valid = if (http) model.validAddress(address.trim()) else command.isNotBlank() &&
        command.lines().size == 1 && !command.trim().contains("://")
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text("添加 MCP 服务器") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    FilterChip(selected = http, onClick = { http = true }, enabled = !busy, label = { Text("HTTP") })
                    FilterChip(selected = !http, onClick = { http = false }, enabled = !busy, label = { Text("stdio") })
                }
                AppTextField(name, { name = it }, label = "服务器名称", enabled = !busy, isError = nameError != null)
                nameError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (http) {
                    AppTextField(address, { address = it }, label = "HTTP(S) 地址", enabled = !busy,
                        isError = address.isNotEmpty() && !valid)
                    if (address.isNotEmpty() && !valid) Text("请输入完整的 HTTP 或 HTTPS 地址", color = MaterialTheme.colorScheme.error)
                } else {
                    AppTextField(command, { command = it }, label = "启动命令", enabled = !busy,
                        isError = command.isNotEmpty() && !valid)
                    AppTextField(args, { args = it }, label = "参数（可选，每行一个）", enabled = !busy,
                        singleLine = false, minLines = 2, maxLines = 5)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            Button(enabled = !busy && name.isNotEmpty() && nameError == null && valid, onClick = {
                val spec = if (http) address.trim() else command.trim() + if (args.isBlank()) "" else "\n$args"
                submit(name, spec)
            }) { Text(if (busy) "正在添加…" else stringResource(R.string.common_add)) }
        }, dismissButton = {
            TextButton(enabled = !busy, onClick = dismiss) { Text(stringResource(R.string.common_cancel)) }
        })
}

@Composable
internal fun CodexExtensionsSection(section: SettingsSection, model: CodexExtensionsViewModel = hiltViewModel()) {
    when (section) {
        SettingsSection.Subagents -> SubagentManager(model)
        SettingsSection.Mcp -> McpServers(model)
        else -> SkillFiles(section, model)
    }
}

@Composable
private fun SkillFiles(section: SettingsSection, model: CodexExtensionsViewModel) {
    val repo = model.repository
    val scope = rememberCoroutineScope()
    val skill = section == SettingsSection.Skills
    var names by remember { mutableStateOf(emptyList<String>()) }
    var name by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try { action() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true } finally { busy = false }
        }
    }
    suspend fun refresh() {
        names = repo.names(skill)
    }
    fun clear() {
        name = ""
        body = ""
        editing = false
    }
    LaunchedEffect(section) { runAction { refresh() } }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (skill) {
            CodexConfigActions()
            NativeExtensions(mcp = false)
        }
        SettingsGroupHeader(when {
            skill -> "~/.agents/skills/<name>/SKILL.md"
            else -> "~/.codex/agents/<name>.toml"
        })
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) Text(stringResource(R.string.common_error), color = MaterialTheme.colorScheme.error)
        SettingsGroup {
            names.forEach { item ->
                SettingsRow(title = item, enabled = !busy, onClick = {
                    runAction {
                        body = repo.read(item, skill)
                        name = item
                        editing = true
                    }
                }, trailing = {
                    TextButton(onClick = { pending = item }, enabled = !busy) { Text(stringResource(R.string.common_delete)) }
                })
            }
            SettingsRow(title = stringResource(R.string.common_refresh), enabled = !busy, onClick = { runAction { refresh() } })
        }
        AppTextField(name, { name = it }, label = stringResource(R.string.common_name), enabled = !editing && !busy,
            isError = name.isNotEmpty() && (!repo.valid(name) || (!editing && name in names)))
        if (!editing) {
            TextButton(enabled = repo.valid(name) && body.isEmpty() && !busy, onClick = {
                body = if (skill) "---\nname: $name\ndescription: Review code changes\n---\nReport regressions with file references."
                else "name = \"$name\"\ndescription = \"Code reviewer\"\ndeveloper_instructions = \"Review changes and report regressions.\""
            }) { Text(stringResource(R.string.cx_templates)) }
        }
        AppTextField(body, { body = it }, enabled = !busy, singleLine = false, minLines = 6, maxLines = 18,
            placeholder = when {
                skill -> "---\nname: $name\ndescription: …\n---\n…"
                else -> "name = \"$name\"\ndescription = \"…\"\ndeveloper_instructions = \"…\""
            })
        Row {
            Button(enabled = !busy && repo.valid(name) && (editing || name !in names) && body.isNotBlank(), onClick = {
                runAction {
                    repo.save(body, name, skill, !editing)
                    clear()
                    refresh()
                }
            }) { Text(stringResource(if (editing) R.string.common_save else R.string.common_add)) }
            TextButton(onClick = { clear() }, enabled = !busy) { Text(stringResource(R.string.common_cancel)) }
        }
    }
    pending?.let { item ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text(stringResource(R.string.common_delete)) },
            text = { Text(item) }, confirmButton = {
                TextButton(onClick = {
                    pending = null
                    runAction {
                        repo.delete(item, skill)
                        if (item == name) clear()
                        refresh()
                    }
                }) { Text(stringResource(R.string.common_delete)) }
            }, dismissButton = {
                TextButton(onClick = { pending = null }) { Text(stringResource(R.string.common_cancel)) }
            })
    }
}
