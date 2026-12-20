package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AdaptiveModalBottomSheet
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.AppTextField
import com.aicode.feature.settings.data.repository.MAX_SFTP_CHANNEL_LIMIT
import com.aicode.feature.settings.data.repository.MAX_SUBAGENT_MAX_RUNNING
import com.aicode.feature.settings.data.repository.MIN_SFTP_CHANNEL_LIMIT
import com.aicode.feature.settings.data.repository.MIN_SUBAGENT_MAX_RUNNING
import com.aicode.feature.settings.data.repository.StartupSessionMode
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check

@Composable
internal fun GeneralSettingsSection(
    startupSessionMode: StartupSessionMode,
    onSelectStartupSessionMode: (StartupSessionMode) -> Unit,
    sftpChannelLimit: Int,
    onSetSftpChannelLimit: (Int) -> Unit,
    subagentMaxRunning: Int,
    onSetSubagentMaxRunning: (Int) -> Unit,
    enterToSend: Boolean,
    onToggleEnterToSend: (Boolean) -> Unit,
    deleteExternalWorkspaceSessions: Boolean,
    onToggleDeleteExternalWorkspaceSessions: (Boolean) -> Unit
) {
    var showStartupSessionSheet by remember { mutableStateOf(false) }
    var editingSftpChannelLimit by remember { mutableStateOf(false) }
    var editingSubagentMaxRunning by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.lg).padding(bottom = Spacing.xl)
    ) {
        SettingsGroupHeader(stringResource(R.string.settings_general_session))
        SettingsGroup {
            SettingsRow(
                title = stringResource(R.string.settings_startup_session),
                onClick = { showStartupSessionSheet = true },
                trailing = { HomeValue(stringResource(startupSessionMode.labelRes())) }
            )
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.settings_enter_to_send),
                subtitle = stringResource(R.string.settings_enter_to_send_desc),
                trailing = { AppSwitch(checked = enterToSend, onCheckedChange = onToggleEnterToSend) }
            )
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.settings_delete_external_workspace_sessions),
                subtitle = stringResource(R.string.settings_delete_external_workspace_sessions_desc),
                trailing = {
                    AppSwitch(checked = deleteExternalWorkspaceSessions, onCheckedChange = onToggleDeleteExternalWorkspaceSessions)
                }
            )
        }
        SettingsGroupHeader(stringResource(R.string.cx_execution_limits))
        SettingsGroup {
            SettingsRow(
                title = stringResource(R.string.settings_subagent_max_running),
                subtitle = stringResource(R.string.settings_subagent_max_running_desc),
                onClick = { editingSubagentMaxRunning = true },
                trailing = { HomeValue(stringResource(R.string.settings_subagent_max_running_value, subagentMaxRunning)) }
            )
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.settings_sftp_channel_limit),
                subtitle = stringResource(R.string.settings_sftp_channel_limit_desc),
                onClick = { editingSftpChannelLimit = true },
                trailing = { HomeValue(stringResource(R.string.settings_sftp_channel_limit_value, sftpChannelLimit)) }
            )
        }
    }

    if (showStartupSessionSheet) {
        StartupSessionSheet(
            selected = startupSessionMode,
            onSelect = {
                onSelectStartupSessionMode(it)
                showStartupSessionSheet = false
            },
            onDismiss = { showStartupSessionSheet = false }
        )
    }
    if (editingSftpChannelLimit) {
        NumberInputDialog(
            title = stringResource(R.string.settings_sftp_channel_limit),
            initialValue = sftpChannelLimit,
            hint = stringResource(R.string.settings_sftp_channel_limit_input_hint),
            minValue = MIN_SFTP_CHANNEL_LIMIT,
            maxValue = MAX_SFTP_CHANNEL_LIMIT,
            onConfirm = {
                onSetSftpChannelLimit(it)
                editingSftpChannelLimit = false
            },
            onDismiss = { editingSftpChannelLimit = false }
        )
    }
    if (editingSubagentMaxRunning) {
        NumberInputDialog(
            title = stringResource(R.string.settings_subagent_max_running),
            initialValue = subagentMaxRunning,
            hint = stringResource(R.string.settings_subagent_max_running_input_hint),
            minValue = MIN_SUBAGENT_MAX_RUNNING,
            maxValue = MAX_SUBAGENT_MAX_RUNNING,
            onConfirm = {
                onSetSubagentMaxRunning(it)
                editingSubagentMaxRunning = false
            },
            onDismiss = { editingSubagentMaxRunning = false }
        )
    }
}

@Composable
internal fun NumberInputDialog(
    title: String,
    initialValue: Int,
    hint: String,
    minValue: Int,
    maxValue: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf(initialValue.toString()) }
    val parsed = text.trim().toIntOrNull()
    val isValid = parsed != null && parsed in minValue..maxValue
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(title) },
        text = {
            AppTextField(
                value = text,
                onValueChange = { input -> text = input.filter { it.isDigit() } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = !isValid,
                supportingText = { Text(hint) }
            )
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let(onConfirm) }, enabled = isValid) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartupSessionSheet(
    selected: StartupSessionMode,
    onSelect: (StartupSessionMode) -> Unit,
    onDismiss: () -> Unit
) {
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = Spacing.xl)
        ) {
            Text(
                text = stringResource(R.string.settings_startup_session),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .padding(horizontal = Spacing.lg)
                    .padding(bottom = Spacing.md)
            )

            StartupSessionMode.entries.forEach { mode ->
                val isSelected = mode == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(mode) }
                        .padding(horizontal = Spacing.lg, vertical = Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(mode.labelRes()),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(mode.descRes()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isSelected) {
                        Icon(
                            imageVector = FeatherIcons.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun StartupSessionMode.labelRes(): Int = when (this) {
    StartupSessionMode.NEW_SESSION -> R.string.settings_startup_session_new
    StartupSessionMode.RECENT_SESSION -> R.string.settings_startup_session_recent
}

private fun StartupSessionMode.descRes(): Int = when (this) {
    StartupSessionMode.NEW_SESSION -> R.string.settings_startup_session_new_desc
    StartupSessionMode.RECENT_SESSION -> R.string.settings_startup_session_recent_desc
}
