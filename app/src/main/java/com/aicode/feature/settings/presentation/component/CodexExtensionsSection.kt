package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppTextField
import com.aicode.core.ui.dialogTextFieldColors
import com.aicode.feature.agent.domain.codex.ExtensionPage
import com.aicode.feature.settings.presentation.CodexExtensionsViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.Plus
import compose.icons.feathericons.RefreshCw
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ExtensionTabs(
    mcp: Boolean,
    selected: ExtensionPage?,
    onSelect: (ExtensionPage?) -> Unit,
    busy: Boolean,
    onRefresh: (() -> Unit)?,
    onAdd: (() -> Unit)? = null,
    canAdd: Boolean = true
) {
    val pages = if (mcp) listOf(null, ExtensionPage.Mcp)
        else listOf(null, ExtensionPage.Skills, ExtensionPage.Hooks, ExtensionPage.Plugins)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ScrollableTabRow(selectedTabIndex = pages.indexOf(selected), modifier = Modifier.weight(1f), edgePadding = Spacing.xs) {
            pages.forEach { page ->
                val label = when (page) {
                    null -> stringResource(if (mcp) R.string.cx_configured_servers else R.string.cx_skill_files)
                    ExtensionPage.Mcp -> stringResource(R.string.cx_mcp_runtime)
                    ExtensionPage.Skills -> stringResource(R.string.cx_native_skills)
                    ExtensionPage.Hooks -> ExtensionPage.Hooks.label
                    ExtensionPage.Plugins -> stringResource(R.string.cx_native_plugins)
                }
                Tab(selected = selected == page, enabled = !busy, onClick = { onSelect(page) }, text = { Text(label) })
            }
        }
        if (onRefresh != null) IconButton(onClick = onRefresh, enabled = !busy) {
            Icon(FeatherIcons.RefreshCw, stringResource(R.string.common_refresh))
        }
        if (onAdd != null) IconButton(onClick = onAdd, enabled = !busy && canAdd) {
            Icon(FeatherIcons.Plus, stringResource(R.string.common_add))
        }
    }
}

@Composable
private fun McpServers(model: CodexExtensionsViewModel) {
    val repo = model.repository
    val context = LocalContext.current
    var runtime by rememberSaveable { mutableStateOf(false) }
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
                val fallback = when {
                    adding -> R.string.cx_mcp_add_error
                    removing != null -> R.string.cx_mcp_remove_error
                    else -> R.string.codex_list_retry
                }
                error = model.failureMessage(e, context.getString(fallback))
            } finally {
                busy = false
            }
        }
    }
    val scroll = rememberScrollState()
    if (runtime) {
        NativeExtensions(ExtensionPage.Mcp, onSelect = { runtime = it != null })
        return
    }
    LaunchedEffect(Unit) { if (names == null) update() }
    val servers = names
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        ExtensionTabs(mcp = true, selected = null, onSelect = { runtime = it != null }, busy = busy,
            onRefresh = { update() }, onAdd = { adding = true }, canAdd = servers != null)
        SettingsGroup(Modifier.padding(horizontal = Spacing.lg).padding(bottom = Spacing.lg).verticalScroll(scroll)) {
            if (servers.isNullOrEmpty()) {
                Column(Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    when {
                        servers != null -> {
                            Text(stringResource(R.string.mcp_empty), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.cx_mcp_empty_hint), color = colors.onSurfaceVariant)
                        }
                        error != null -> {
                            Text(error.orEmpty(), color = colors.error)
                        }
                        else -> {
                            Text(stringResource(R.string.common_loading), color = colors.onSurfaceVariant)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            } else {
                servers.forEachIndexed { index, item ->
                    if (index > 0) SettingsDivider()
                    SettingsRow(title = item, enabled = !busy, onClick = null, trailing = {
                        TextButton(onClick = { removing = item }, enabled = !busy) {
                            Text(stringResource(R.string.common_delete), color = colors.error)
                        }
                    })
                }
            }
        }
    }
    if (adding) McpAddDialog(model, servers.orEmpty(), busy, error, ::dismiss) { name, spec -> update(name, spec) }
    removing?.let { item ->
        AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(stringResource(R.string.cx_mcp_remove_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.cx_mcp_remove_message, item))
                    error?.let { Text(it, color = colors.error) }
                }
            }, confirmButton = {
                TextButton(enabled = !busy, onClick = { update(item) }) {
                    Text(stringResource(if (busy) R.string.common_batch_deleting else R.string.common_delete), color = colors.error)
                }
            }, dismissButton = {
                TextButton(enabled = !busy, onClick = ::dismiss) { Text(stringResource(R.string.common_cancel)) }
            })
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
        name in names -> stringResource(R.string.cx_mcp_duplicate)
        name.isNotEmpty() && !model.repository.valid(name) -> stringResource(R.string.cx_mcp_invalid_name)
        else -> null
    }
    val valid = if (http) model.validAddress(address.trim()) else command.isNotBlank() &&
        command.lines().size == 1 && !command.trim().contains("://")
    val fieldColors = dialogTextFieldColors()
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(stringResource(R.string.settings_add_mcp_server)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    FilterChip(selected = http, onClick = { http = true }, enabled = !busy, label = { Text("HTTP") })
                    FilterChip(selected = !http, onClick = { http = false }, enabled = !busy, label = { Text("stdio") })
                }
                AppTextField(name, { name = it }, label = stringResource(R.string.cx_mcp_name), colors = fieldColors,
                    enabled = !busy, isError = nameError != null)
                nameError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (http) {
                    AppTextField(address, { address = it }, label = stringResource(R.string.cx_mcp_address),
                        colors = fieldColors, enabled = !busy,
                        isError = address.isNotEmpty() && !valid)
                    if (address.isNotEmpty() && !valid) {
                        Text(stringResource(R.string.cx_mcp_invalid_address), color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    AppTextField(command, { command = it }, label = stringResource(R.string.mcp_command),
                        colors = fieldColors, enabled = !busy,
                        isError = command.isNotEmpty() && !valid)
                    AppTextField(args, { args = it }, label = stringResource(R.string.cx_mcp_args),
                        colors = fieldColors, enabled = !busy,
                        singleLine = false, minLines = 2, maxLines = 5)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            Button(enabled = !busy && name.isNotEmpty() && nameError == null && valid, onClick = {
                val spec = if (http) address.trim() else command.trim() + if (args.isBlank()) "" else "\n$args"
                submit(name, spec)
            }) { Text(stringResource(if (busy) R.string.cx_mcp_adding else R.string.common_add)) }
        }, dismissButton = {
            TextButton(enabled = !busy, onClick = dismiss) { Text(stringResource(R.string.common_cancel)) }
        })
}

@Composable
internal fun CodexExtensionsSection(section: SettingsSection, model: CodexExtensionsViewModel = hiltViewModel()) {
    when (section) {
        SettingsSection.Subagents -> SubagentManager(model)
        SettingsSection.Mcp -> McpServers(model)
        SettingsSection.Skills -> SkillFiles(model)
        else -> Unit
    }
}

private enum class SkillMode { List, Create, Edit }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkillFiles(model: CodexExtensionsViewModel) {
    val repo = model.repository
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf<ExtensionPage?>(null) }
    var mode by rememberSaveable { mutableStateOf(SkillMode.List) }
    val listState = rememberLazyListState()
    val editorScroll = key(mode) { rememberScrollState() }
    var names by remember { mutableStateOf<List<String>?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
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
        names = repo.names(skill = true)
    }
    fun clear() {
        name = ""
        body = ""
        mode = SkillMode.List
        failed = false
    }
    val nativePage = page
    if (nativePage != null) {
        NativeExtensions(nativePage, onSelect = { page = it })
        return
    }
    LaunchedEffect(Unit) { if (names == null) runAction { refresh() } }
    val showEditor = mode != SkillMode.List
    Column(Modifier.fillMaxSize().imePadding(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        ExtensionTabs(mcp = false, selected = null, onSelect = { page = it }, busy = busy,
            onRefresh = if (showEditor) null else { { runAction { refresh() } } },
            onAdd = if (showEditor) null else { { mode = SkillMode.Create } }, canAdd = names != null)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) Text(stringResource(R.string.common_error), Modifier.padding(horizontal = Spacing.lg),
            color = MaterialTheme.colorScheme.error)
        if (!showEditor) {
            LazyColumn(state = listState, contentPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                if (names?.isEmpty() == true) item {
                    Text(stringResource(R.string.cx_native_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(names.orEmpty(), key = { it }) { item ->
                    LazyGroupItem {
                        SettingsRow(title = item, enabled = !busy, onClick = {
                            runAction {
                                body = repo.read(item, skill = true)
                                name = item
                                mode = SkillMode.Edit
                            }
                        }, trailing = {
                            TextButton(onClick = { pending = item }, enabled = !busy) {
                                Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                            }
                        })
                    }
                }
            }
        } else {
            val editing = mode == SkillMode.Edit
            val validName = repo.valid(name) && (editing || name !in names.orEmpty())
            Column(Modifier.verticalScroll(editorScroll).padding(horizontal = Spacing.lg).padding(bottom = Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text("~/.agents/skills/${name.ifBlank { "<name>" }}/SKILL.md", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                AppTextField(name, { name = it }, label = stringResource(R.string.common_name), enabled = !editing && !busy,
                    isError = name.isNotEmpty() && !validName)
                if (!editing) {
                    TextButton(enabled = validName && body.isEmpty() && !busy, onClick = {
                        body = "---\nname: $name\ndescription: Review code changes\n---\nReport regressions with file references."
                    }) { Text(stringResource(R.string.cx_skill_template)) }
                }
                AppTextField(body, { body = it }, enabled = !busy, singleLine = false, minLines = 6, maxLines = 18,
                    placeholder = "---\nname: $name\ndescription: …\n---\n…")
                FlowRow {
                    Button(enabled = !busy && validName && body.isNotBlank(), onClick = {
                        runAction {
                            repo.save(body, name, skill = true, create = !editing)
                            clear()
                            refresh()
                        }
                    }) { Text(stringResource(if (editing) R.string.common_save else R.string.common_add)) }
                    TextButton(onClick = { clear() }, enabled = !busy) { Text(stringResource(R.string.common_cancel)) }
                }
            }
        }
    }
    pending?.let { item ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text(stringResource(R.string.common_delete)) },
            text = { Text(item) }, confirmButton = {
                TextButton(onClick = {
                    pending = null
                    runAction {
                        repo.delete(item, skill = true)
                        refresh()
                    }
                }) { Text(stringResource(R.string.common_delete)) }
            }, dismissButton = {
                TextButton(onClick = { pending = null }) { Text(stringResource(R.string.common_cancel)) }
            })
    }
}
