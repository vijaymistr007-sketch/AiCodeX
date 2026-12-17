package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.semanticColors
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.presentation.AgentEngineViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.FileText
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Server
import compose.icons.feathericons.Shield
import compose.icons.feathericons.Sliders
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.User

internal val LocalShowReasoning = androidx.compose.runtime.compositionLocalOf { false }

@Composable
internal fun CodexOverview(
    viewModel: AgentEngineViewModel = hiltViewModel(),
    onOpen: (() -> Unit)? = null
) {
    val providers by viewModel.providerList.collectAsStateWithLifecycle()
    val selected by viewModel.activeProviderId.collectAsStateWithLifecycle()
    val override by viewModel.model.collectAsStateWithLifecycle()
    val active = providers.firstOrNull { it.id == selected }
    val source = active?.name ?: stringResource(R.string.cx_default_source)
    val model = override.ifBlank { active?.model.orEmpty() }
    val colors = MaterialTheme.colorScheme
    val home = LocalSettingsHome.current
    SettingsGroup {
        Row(
            Modifier.fillMaxWidth().then(if (onOpen == null) Modifier else Modifier.clickable(onClick = onOpen))
                .padding(horizontal = if (home) Spacing.xs else Spacing.lg, vertical = Spacing.lg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(if (home) 52.dp else 44.dp).background(colors.onSurface, RoundedCornerShape(Radius.mdLarge)), Alignment.Center) {
                Icon(FeatherIcons.Terminal, null, Modifier.size(if (home) 32.dp else 24.dp), tint = colors.surface)
                if (home) Box(Modifier.align(Alignment.BottomCenter).size(Spacing.xl, Spacing.xs)
                    .background(MaterialTheme.semanticColors.success, RoundedCornerShape(Radius.xs)))
            }
            Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
                Text(stringResource(if (onOpen == null) R.string.settings_agent_engine_codex else R.string.cx_engine),
                    style = if (home) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
                Text(if (home && active == null && model.isBlank()) stringResource(R.string.cx_home_hint)
                    else listOf(source, model).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (onOpen != null) Icon(FeatherIcons.ChevronRight, null, tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
fun AgentEngineSection(
    viewModel: AgentEngineViewModel = hiltViewModel(),
    onOpenAccount: () -> Unit = {},
    onOpenProviders: () -> Unit = {},
    onOpenPrompt: () -> Unit = {},
    onOpenSessions: () -> Unit = {}
) {
    val autoApprove by viewModel.autoApprove.collectAsStateWithLifecycle()
    val model by viewModel.model.collectAsStateWithLifecycle()
    val effort by viewModel.effort.collectAsStateWithLifecycle()
    val providers by viewModel.providerList.collectAsStateWithLifecycle()
    val options = listOf("", "low", "medium", "high", "xhigh")
    val labels = stringArrayResource(R.array.cx_efforts)
    var editingModel by rememberSaveable { mutableStateOf(false) }
    var pickingEffort by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg)) {
        CodexOverview(viewModel)
        SettingsGroupHeader(stringResource(R.string.cx_connection))
        SettingsGroup {
            SettingsRow(FeatherIcons.User, stringResource(R.string.codex_login_title), onOpenAccount,
                trailing = { SettingValue("ChatGPT") })
            SettingsDivider()
            SettingsRow(FeatherIcons.Server, stringResource(R.string.codex_provider_title), onOpenProviders,
                trailing = { SettingValue(stringResource(R.string.cx_provider_count, providers.size)) })
        }
        SettingsGroupHeader(stringResource(R.string.cx_models))
        SettingsGroup {
            SettingsRow(FeatherIcons.Cpu, stringResource(R.string.settings_codex_model), { editingModel = true },
                subtitle = model.takeIf { it.isNotBlank() },
                trailing = { if (model.isBlank()) SettingValue(stringResource(R.string.cx_follow)) })
            SettingsDivider()
            SettingsRow(FeatherIcons.Sliders, stringResource(R.string.settings_codex_effort), { pickingEffort = true },
                trailing = { SettingValue(labels.getOrNull(options.indexOf(effort)) ?: effort) })
            SettingsDivider()
            SettingsRow(FeatherIcons.MessageSquare, stringResource(R.string.cx_show_summary),
                subtitle = stringResource(R.string.cx_summary_hint),
                trailing = { AppSwitch(checked = LocalShowReasoning.current, onCheckedChange = viewModel::setShowReasoning) })
        }
        SettingsGroupHeader(stringResource(R.string.cx_behavior))
        SettingsGroup {
            SettingsRow(FeatherIcons.FileText, stringResource(R.string.settings_codex_prompt), onOpenPrompt,
                trailing = { SettingValue("AGENTS.md") })
            SettingsDivider()
            SettingsRow(FeatherIcons.MessageSquare, stringResource(R.string.settings_codex_sessions), onOpenSessions)
            SettingsDivider()
            SettingsRow(FeatherIcons.Shield, stringResource(R.string.settings_agent_engine_auto_approve),
                subtitle = stringResource(if (autoApprove) R.string.cx_auto_on else R.string.cx_auto_off),
                trailing = { AppSwitch(checked = autoApprove, onCheckedChange = viewModel::setAutoApprove) })
        }
    }
    if (editingModel) {
        var draft by rememberSaveable { mutableStateOf(model) }
        AlertDialog(
            onDismissRequest = { editingModel = false },
            title = { Text(stringResource(R.string.settings_codex_model)) },
            text = {
                Column {
                    AppTextField(value = draft, onValueChange = { draft = it },
                        placeholder = stringResource(R.string.cx_follow),
                        supportingText = { Text(stringResource(R.string.cx_override)) })
                    if (draft.isNotBlank()) TextButton(onClick = { draft = "" }) { Text(stringResource(R.string.cx_follow)) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setModel(draft)
                    editingModel = false
                }) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editingModel = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
    if (pickingEffort) {
        AlertDialog(
            onDismissRequest = { pickingEffort = false },
            title = { Text(stringResource(R.string.settings_codex_effort)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    options.forEachIndexed { index, option ->
                        Row(Modifier.fillMaxWidth().selectable(option == effort, role = Role.RadioButton, onClick = {
                            viewModel.setEffort(option)
                            pickingEffort = false
                        }).padding(vertical = Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = option == effort, onClick = null)
                            Text(labels[index], Modifier.padding(start = Spacing.md))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingEffort = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun SettingValue(value: String) {
    Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
