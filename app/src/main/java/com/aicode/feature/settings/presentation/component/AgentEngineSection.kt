package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.AppTextField
import com.aicode.feature.agent.domain.codex.cliEfforts
import com.aicode.feature.settings.presentation.AgentEngineViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.ChevronsDown
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Layers
import compose.icons.feathericons.Target
import compose.icons.feathericons.Server
import compose.icons.feathericons.Sliders
import compose.icons.feathericons.User

internal val LocalShowReasoning = androidx.compose.runtime.compositionLocalOf { false }

@Composable
internal fun CodexOverview(
    viewModel: AgentEngineViewModel = hiltViewModel(),
    onOpen: () -> Unit
) {
    val providers by viewModel.providerList.collectAsStateWithLifecycle()
    val selected by viewModel.activeProviderId.collectAsStateWithLifecycle()
    val override by viewModel.model.collectAsStateWithLifecycle()
    val active = providers.firstOrNull { it.id == selected }
    val source = active?.name ?: stringResource(R.string.cx_default_source)
    val model = override.ifBlank { active?.model.orEmpty() }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painterResource(R.drawable.codex_engine), null, tint = androidx.compose.ui.graphics.Color.Unspecified,
            modifier = Modifier.size(Spacing.xxl))
        Column(Modifier.weight(1f).padding(horizontal = Spacing.md)) {
            Text(stringResource(R.string.cx_engine), style = MaterialTheme.typography.titleMedium)
            Text(listOf(source, model).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(FeatherIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(Spacing.lg + Spacing.xs))
    }
}

@Composable
fun AgentEngineSection(
    viewModel: AgentEngineViewModel = hiltViewModel(),
    autoExpandReasoning: Boolean,
    onToggleAutoExpandReasoning: (Boolean) -> Unit,
    onOpenAccount: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenSessions: () -> Unit
) {
    val model by viewModel.model.collectAsStateWithLifecycle()
    val showSummary = LocalShowReasoning.current
    val preferredEffort by viewModel.effort.collectAsStateWithLifecycle()
    val providers by viewModel.providerList.collectAsStateWithLifecycle()
    val selected by viewModel.activeProviderId.collectAsStateWithLifecycle()
    val active = providers.firstOrNull { it.id == selected }
    val compactPercent by viewModel.compactPercent.collectAsStateWithLifecycle(initialValue = 85)
    val goalTokens by viewModel.goalTokens.collectAsStateWithLifecycle(initialValue = 500_000)
    val retries by viewModel.networkRetries.collectAsStateWithLifecycle(initialValue = 6)
    var editingLimit by rememberSaveable { mutableStateOf<Int?>(null) }
    val modelId = model.ifBlank { active?.model.orEmpty() }
    val options = active?.profiles?.get(modelId).cliEfforts()
    val effort = preferredEffort.takeIf { it in options }.orEmpty()
    val defaultLabel = stringArrayResource(R.array.cx_efforts).first()
    val labels = options.map {
        when (it) {
            "none" -> stringResource(R.string.common_close)
            "minimal" -> stringResource(R.string.chat_reasoning_effort_minimal)
            "low" -> stringResource(R.string.chat_reasoning_effort_low)
            "medium" -> stringResource(R.string.chat_reasoning_effort_medium)
            "high" -> stringResource(R.string.chat_reasoning_effort_high)
            "xhigh" -> stringResource(R.string.chat_reasoning_effort_xhigh)
            "max" -> stringResource(R.string.chat_reasoning_effort_max)
            else -> defaultLabel
        }
    }
    var editingModel by rememberSaveable { mutableStateOf(false) }
    var pickingEffort by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = Spacing.lg).padding(bottom = Spacing.xl)) {
        SettingsGroupHeader(stringResource(R.string.cx_connection))
        SettingsGroup {
            SettingsRow(FeatherIcons.User, stringResource(R.string.codex_login_title), onOpenAccount,
                trailing = { SettingValue("ChatGPT") })
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.Server, stringResource(R.string.codex_provider_title), onOpenProviders,
                trailing = { SettingValue(stringResource(R.string.cx_provider_count, providers.size)) })
        }
        SettingsGroupHeader(stringResource(R.string.cx_models))
        SettingsGroup {
            SettingsRow(FeatherIcons.Cpu, stringResource(R.string.settings_codex_model), { editingModel = true },
                subtitle = model.takeIf { it.isNotBlank() },
                trailing = { if (model.isBlank()) SettingValue(stringResource(R.string.cx_follow)) })
            if (options.size > 1) {
                SettingsDivider(insetForIcon = true)
                SettingsRow(FeatherIcons.Sliders, stringResource(R.string.settings_codex_effort), { pickingEffort = true },
                    trailing = { SettingValue(labels[options.indexOf(effort)]) })
            }
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.MessageSquare, stringResource(R.string.cx_show_summary),
                subtitle = stringResource(R.string.cx_summary_hint),
                trailing = { AppSwitch(checked = showSummary, onCheckedChange = viewModel::setShowReasoning) })
            if (showSummary) {
                SettingsDivider(insetForIcon = true)
                SettingsRow(FeatherIcons.ChevronsDown, stringResource(R.string.settings_auto_expand_reasoning),
                    subtitle = stringResource(R.string.settings_auto_expand_reasoning_desc),
                    trailing = { AppSwitch(checked = autoExpandReasoning, onCheckedChange = onToggleAutoExpandReasoning) })
            }
        }
        SettingsGroupHeader(stringResource(R.string.cx_runtime))
        SettingsGroup {
            SettingsRow(FeatherIcons.Layers, stringResource(R.string.cx_compaction),
                onClick = { editingLimit = R.string.cx_compaction },
                subtitle = stringResource(R.string.cx_compaction_desc),
                trailing = { HomeValue(stringResource(R.string.settings_percent_value, compactPercent)) })
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.Target, stringResource(R.string.cx_goal_budget),
                onClick = { editingLimit = R.string.cx_goal_budget },
                subtitle = stringResource(R.string.cx_goal_budget_desc),
                trailing = { HomeValue(stringResource(R.string.settings_tokens_value, goalTokens)) })
            SettingsDivider(insetForIcon = true)
            SettingsRow(FeatherIcons.RefreshCw, stringResource(R.string.settings_max_network_retries),
                onClick = { editingLimit = R.string.settings_max_network_retries },
                subtitle = stringResource(R.string.cx_retry_desc),
                trailing = { HomeValue(stringResource(R.string.settings_retries_count, retries.coerceIn(0, 100))) })
        }
        SettingsGroupHeader(stringResource(R.string.cx_session_tools))
        SettingsGroup {
            SettingsRow(FeatherIcons.MessageSquare, stringResource(R.string.settings_codex_sessions), onOpenSessions)
            CodexConfigActions()
        }
    }
    when (editingLimit) {
        R.string.cx_compaction -> NumberInputDialog(stringResource(R.string.cx_compaction), compactPercent,
            stringResource(R.string.settings_compaction_threshold_input_hint), 1, 100,
            { viewModel.setCompactPercent(it); editingLimit = null }, { editingLimit = null })
        R.string.cx_goal_budget -> NumberInputDialog(stringResource(R.string.cx_goal_budget), goalTokens,
            stringResource(R.string.settings_goal_max_tokens_input_hint), 1000, Int.MAX_VALUE,
            { viewModel.setGoalTokens(it); editingLimit = null }, { editingLimit = null })
        R.string.settings_max_network_retries -> NumberInputDialog(stringResource(R.string.settings_max_network_retries),
            retries.coerceIn(0, 100), stringResource(R.string.cx_retry_hint), 0, 100,
            { viewModel.setNetworkRetries(it); editingLimit = null }, { editingLimit = null })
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
    if (pickingEffort && options.size > 1) {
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
