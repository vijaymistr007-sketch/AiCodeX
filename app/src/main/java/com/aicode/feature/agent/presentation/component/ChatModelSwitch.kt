package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.presentation.AgentEngineViewModel
import com.aicode.feature.settings.presentation.CodexProviderViewModel

@Composable
internal fun ChatModelSwitch(
    enabled: Boolean,
    engine: AgentEngineViewModel = hiltViewModel(),
    provider: CodexProviderViewModel = hiltViewModel(),
) {
    val providers by engine.providerList.collectAsStateWithLifecycle()
    val id by engine.activeProviderId.collectAsStateWithLifecycle()
    val model by engine.model.collectAsStateWithLifecycle()
    val effort by engine.effort.collectAsStateWithLifecycle()
    val active = providers.firstOrNull { it.id == id }
    val fallback = stringResource(R.string.cx_default_source)
    val follow = stringResource(R.string.cx_follow)
    val options = listOf("", "low", "medium", "high", "xhigh")
    val labels = stringArrayResource(R.array.cx_efforts)
    val strength = labels.getOrNull(options.indexOf(effort)) ?: effort
    val display = model.ifBlank { active?.model.orEmpty() }.ifBlank { follow }
    var open by rememberSaveable(enabled) { mutableStateOf(false) }
    Row(
        Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .clickable(enabled = enabled) { open = true }.padding(horizontal = Spacing.md, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$display · ${active?.name ?: fallback}", Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("  $strength ▾", style = MaterialTheme.typography.labelSmall, maxLines = 1,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!open || !enabled) return
    var draft by rememberSaveable(model) { mutableStateOf(model) }
    var selected by rememberSaveable(id) { mutableStateOf(id) }
    var level by rememberSaveable(effort) { mutableStateOf(effort) }
    val target = providers.firstOrNull { it.id == selected }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.cx_models)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SwitchChoices(stringResource(R.string.codex_provider_title),
                    listOf(fallback) + providers.map { it.name },
                    if (selected == null) 0 else providers.indexOfFirst { it.id == selected } + 1,
                ) { selected = providers.getOrNull(it - 1)?.id }
                Text(stringResource(R.string.settings_codex_model), style = MaterialTheme.typography.titleSmall)
                AppTextField(value = draft, onValueChange = { draft = it },
                    placeholder = target?.model?.takeIf { it.isNotBlank() } ?: follow,
                    supportingText = { Text(stringResource(R.string.cx_override)) })
                if (draft.isNotBlank()) TextButton(onClick = { draft = "" }) { Text(follow) }
                SwitchChoices(stringResource(R.string.settings_codex_effort), labels.toList(),
                    options.indexOf(level)) { level = options[it] }
            }
        },
        confirmButton = {
            TextButton(enabled = selected == null || target != null, onClick = {
                if (selected != id) provider.select(selected)
                if (draft.trim() != model) engine.setModel(draft.trim())
                if (level != effort) engine.setEffort(level)
                open = false
            }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

@Composable
private fun SwitchChoices(title: String, labels: List<String>, current: Int, choose: (Int) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    labels.forEachIndexed { index, label ->
        Row(Modifier.fillMaxWidth().clickable { choose(index) }.padding(vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = index == current, onClick = null)
            Text(label, Modifier.padding(start = Spacing.sm))
        }
    }
}
