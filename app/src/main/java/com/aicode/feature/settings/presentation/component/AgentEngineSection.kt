package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.presentation.AgentEngineViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.FileText
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Server
import compose.icons.feathericons.Shield
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.User

/**
 * 「Agent 引擎」设置页：AiCodeX 只使用 Codex 引擎（`codex app-server`）。
 */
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
    var editingModel by remember { mutableStateOf(false) }
    var pickingEffort by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Spacing.xl)
    ) {
        SettingsGroupHeader(text = stringResource(R.string.settings_agent_engine))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Terminal,
                title = stringResource(R.string.settings_agent_engine_codex),
                subtitle = stringResource(R.string.settings_agent_engine_codex_desc),
                trailing = {
                    Text(
                        text = stringResource(R.string.settings_agent_engine_active),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.User,
                title = stringResource(R.string.codex_login_title),
                subtitle = stringResource(R.string.codex_login_account_hint),
                onClick = onOpenAccount
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.Server,
                title = stringResource(R.string.codex_provider_title),
                subtitle = stringResource(R.string.codex_provider_hint),
                onClick = onOpenProviders
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.FileText,
                title = stringResource(R.string.settings_codex_prompt),
                subtitle = stringResource(R.string.settings_codex_prompt_hint),
                onClick = onOpenPrompt
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.MessageSquare,
                title = stringResource(R.string.settings_codex_sessions),
                subtitle = stringResource(R.string.settings_codex_sessions_empty),
                onClick = onOpenSessions
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.Shield,
                title = stringResource(R.string.settings_agent_engine_auto_approve),
                subtitle = stringResource(R.string.settings_agent_engine_auto_approve_desc),
                trailing = {
                    AppSwitch(
                        checked = autoApprove,
                        onCheckedChange = { viewModel.setAutoApprove(it) }
                    )
                }
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.Terminal,
                title = stringResource(R.string.settings_codex_model),
                subtitle = model.ifBlank { stringResource(R.string.settings_codex_model_default) },
                onClick = { editingModel = true }
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.Terminal,
                title = stringResource(R.string.settings_codex_effort),
                subtitle = effort.ifBlank { stringResource(R.string.settings_codex_model_default) },
                onClick = { pickingEffort = true }
            )
        }
        Text(
            text = stringResource(R.string.settings_agent_engine_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.semanticColors.subtleText,
            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
        )
    }

    if (editingModel) {
        var draft by remember { mutableStateOf(model) }
        AlertDialog(
            onDismissRequest = { editingModel = false },
            title = { Text(stringResource(R.string.settings_codex_model)) },
            text = {
                AppTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = stringResource(R.string.settings_codex_model_default)
                )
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
                Column {
                    for (option in listOf("", "low", "medium", "high", "xhigh")) {
                        Text(
                            text = option.ifBlank { stringResource(R.string.settings_codex_model_default) },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setEffort(option)
                                    pickingEffort = false
                                }
                                .padding(vertical = Spacing.sm)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingEffort = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}
