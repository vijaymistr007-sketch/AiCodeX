package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
internal fun CodexExtensionsSection(section: SettingsSection, model: CodexExtensionsViewModel = hiltViewModel()) = key(section) {
    val repo = model.repository
    val scope = rememberCoroutineScope()
    val mcp = section == SettingsSection.Mcp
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
        names = if (mcp) repo.servers() else repo.names(skill)
    }
    fun clear() {
        name = ""
        body = ""
        editing = false
    }
    LaunchedEffect(section) { runAction { refresh() } }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        SettingsGroupHeader(when {
            mcp -> "~/.codex/config.toml · mcp_servers"
            skill -> "~/.agents/skills/<name>/SKILL.md"
            else -> "~/.codex/agents/<name>.toml"
        })
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) Text(stringResource(R.string.common_error), color = MaterialTheme.colorScheme.error)
        SettingsGroup {
            names.forEach { item ->
                SettingsRow(title = item, enabled = !busy, onClick = if (mcp) null else ({
                    runAction {
                        body = repo.read(item, skill)
                        name = item
                        editing = true
                    }
                }), trailing = {
                    TextButton(onClick = { pending = item }, enabled = !busy) { Text(stringResource(R.string.common_delete)) }
                })
            }
            SettingsRow(title = stringResource(R.string.common_refresh), enabled = !busy, onClick = { runAction { refresh() } })
        }
        AppTextField(name, { name = it }, label = stringResource(R.string.common_name), enabled = !editing && !busy,
            isError = name.isNotEmpty() && (!repo.valid(name) || (!editing && name in names)))
        if (!mcp && !editing) {
            TextButton(enabled = repo.valid(name) && body.isEmpty() && !busy, onClick = {
                body = if (skill) "---\nname: $name\ndescription: Review code changes\n---\nReport regressions with file references."
                else "name = \"$name\"\ndescription = \"Code reviewer\"\ndeveloper_instructions = \"Review changes and report regressions.\""
            }) { Text(stringResource(R.string.cx_templates)) }
        }
        AppTextField(body, { body = it }, enabled = !busy, singleLine = false, minLines = 6, maxLines = 18,
            placeholder = when {
                mcp -> stringResource(R.string.cx_server_spec)
                skill -> "---\nname: $name\ndescription: …\n---\n…"
                else -> "name = \"$name\"\ndescription = \"…\"\ndeveloper_instructions = \"…\""
            })
        Row {
            Button(enabled = !busy && repo.valid(name) && (editing || name !in names) && body.isNotBlank(), onClick = {
                runAction {
                    if (mcp) repo.server(name, body) else repo.save(body, name, skill, !editing)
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
                        if (mcp) repo.server(item, null) else repo.delete(item, skill)
                        if (item == name) clear()
                        refresh()
                    }
                }) { Text(stringResource(R.string.common_delete)) }
            }, dismissButton = {
                TextButton(onClick = { pending = null }) { Text(stringResource(R.string.common_cancel)) }
            })
    }
}
