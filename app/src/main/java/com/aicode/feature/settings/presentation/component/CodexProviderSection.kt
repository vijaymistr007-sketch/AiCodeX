package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.theme.semanticColors
import com.aicode.core.ui.AdaptiveModalBottomSheet
import com.aicode.core.ui.AppTextField
import com.aicode.feature.agent.domain.codex.CodexProvider
import com.aicode.feature.agent.presentation.component.AgentActionButton
import com.aicode.feature.settings.presentation.CodexProviderViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Server
import compose.icons.feathericons.Terminal

/**
 * 「自定义供应商」设置页：管理 Codex 的 baseUrl / 模型 / 多把 API Key。
 */
@Composable
fun CodexProviderSection(
    viewModel: CodexProviderViewModel = hiltViewModel()
) {
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val activeId by viewModel.activeId.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val querying by viewModel.querying.collectAsStateWithLifecycle()
    val queryError by viewModel.queryError.collectAsStateWithLifecycle()

    var showEditor by remember { mutableStateOf(false) }
    var editingProvider by remember { mutableStateOf<CodexProvider?>(null) }
    var deletingProvider by remember { mutableStateOf<CodexProvider?>(null) }

    val currentEditing = editingProvider?.let { target ->
        providers.firstOrNull { it.id == target.id } ?: target
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = Spacing.xl)
    ) {
        SettingsGroupHeader(text = stringResource(R.string.codex_provider_title))
        SettingsGroup {
            SettingsRow(
                icon = FeatherIcons.Terminal,
                title = stringResource(R.string.codex_provider_official),
                subtitle = stringResource(R.string.codex_provider_official_hint),
                onClick = { viewModel.select(null) },
                trailing = {
                    if (activeId == null) {
                        Text(
                            text = stringResource(R.string.codex_provider_active),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )
            SettingsDivider()
            SettingsRow(
                icon = FeatherIcons.Plus,
                title = stringResource(R.string.codex_provider_add_custom),
                onClick = {
                    editingProvider = null
                    viewModel.clearQuery()
                    viewModel.clearMessage()
                    showEditor = true
                }
            )
        }

        if (providers.isEmpty()) {
            Text(
                text = stringResource(R.string.codex_provider_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            )
        } else {
            SettingsGroupHeader(text = stringResource(R.string.codex_providers))
            SettingsGroup {
                providers.forEachIndexed { index, provider ->
                    if (index > 0) SettingsDivider()
                    SettingsRow(
                        icon = FeatherIcons.Server,
                        title = provider.name,
                        subtitle = "${provider.model} · ${provider.baseUrl}",
                        onClick = {
                            editingProvider = provider
                            viewModel.clearQuery()
                            viewModel.clearMessage()
                            showEditor = true
                        },
                        trailing = {
                            if (activeId == provider.id) {
                                Text(
                                    text = stringResource(R.string.codex_provider_active),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                AgentActionButton(
                                    text = stringResource(R.string.codex_provider_use),
                                    onClick = { viewModel.select(provider.id) }
                                )
                            }
                        }
                    )
                }
            }
        }

        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)
            )
        }
    }

    if (showEditor) {
        CodexProviderEditorSheet(
            provider = currentEditing,
            busy = busy,
            models = models,
            querying = querying,
            queryError = queryError,
            message = message,
            onQuery = viewModel::queryModels,
            onSave = { name, baseUrl, model, apiKey, onSaved ->
                viewModel.save(currentEditing?.id, name, baseUrl, model, apiKey, onSaved)
            },
            onImportKeys = { text ->
                currentEditing?.let { viewModel.importKeys(it.id, text) }
            },
            onSelectKey = { keyId ->
                currentEditing?.let { viewModel.selectKey(it.id, keyId) }
            },
            onDeleteKey = { keyId ->
                currentEditing?.let { viewModel.deleteKey(it.id, keyId) }
            },
            onDeleteProvider = {
                deletingProvider = currentEditing
                showEditor = false
            },
            onDismiss = {
                showEditor = false
                viewModel.clearQuery()
            }
        )
    }

    deletingProvider?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingProvider = null },
            title = { Text(stringResource(R.string.codex_provider_delete_title)) },
            text = { Text(stringResource(R.string.codex_provider_delete_body, target.name)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(target.id)
                    deletingProvider = null
                }) {
                    Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingProvider = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CodexProviderEditorSheet(
    provider: CodexProvider?,
    busy: Boolean,
    models: List<String>,
    querying: Boolean,
    queryError: String?,
    message: String?,
    onQuery: (String, String) -> Unit,
    onSave: (String, String, String, String, () -> Unit) -> Unit,
    onImportKeys: (String) -> Unit,
    onSelectKey: (String) -> Unit,
    onDeleteKey: (String) -> Unit,
    onDeleteProvider: () -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(provider?.id) { mutableStateOf(provider?.name.orEmpty()) }
    var baseUrl by remember(provider?.id) { mutableStateOf(provider?.baseUrl.orEmpty()) }
    var model by remember(provider?.id) { mutableStateOf(provider?.model.orEmpty()) }
    var apiKey by remember(provider?.id) { mutableStateOf("") }
    var importText by remember(provider?.id) { mutableStateOf("") }

    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.semanticColors.cardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.lg, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(
                    if (provider == null) R.string.codex_provider_add_title
                    else R.string.codex_provider_edit_title
                ),
                style = MaterialTheme.typography.titleMedium
            )
            AppTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.codex_provider_name),
                placeholder = stringResource(R.string.codex_provider_name_hint)
            )
            AppTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = stringResource(R.string.codex_provider_url),
                placeholder = stringResource(R.string.codex_provider_url_hint)
            )
            AppTextField(
                value = model,
                onValueChange = { model = it },
                label = stringResource(R.string.codex_provider_model_id),
                placeholder = stringResource(R.string.codex_provider_model_hint)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                AgentActionButton(
                    text = if (querying) stringResource(R.string.codex_provider_querying)
                    else stringResource(R.string.codex_provider_query),
                    onClick = { onQuery(baseUrl, apiKey) },
                    enabled = !querying && baseUrl.isNotBlank() && apiKey.isNotBlank()
                )
                if (provider != null && apiKey.isBlank()) {
                    Text(
                        text = stringResource(R.string.codex_provider_query_need_key),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                }
            }
            if (querying) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            queryError?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (models.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.codex_provider_choose_model),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    models.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { model = item }
                                .padding(vertical = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            if (item == model) {
                                Icon(
                                    imageVector = FeatherIcons.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
            AppTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = stringResource(R.string.codex_provider_keys),
                placeholder = stringResource(
                    if (provider == null) R.string.codex_provider_single_key
                    else R.string.codex_provider_keep_hint
                ),
                visualTransformation = PasswordVisualTransformation()
            )
            if (provider != null && baseUrl.trim().trimEnd('/') != provider.baseUrl) {
                Text(
                    text = stringResource(R.string.codex_provider_reset_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
            }
            if (provider != null) {
                Text(
                    text = stringResource(R.string.codex_keys_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (provider.keys.isEmpty()) {
                    Text(
                        text = stringResource(R.string.codex_keys_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
                } else {
                    provider.keys.forEach { key ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = key.label,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            if (key.active) {
                                Text(
                                    text = stringResource(R.string.codex_keys_active),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                TextButton(onClick = { onSelectKey(key.id) }) {
                                    Text(stringResource(R.string.codex_keys_switch))
                                }
                            }
                            TextButton(onClick = { onDeleteKey(key.id) }) {
                                Text(
                                    text = stringResource(R.string.codex_keys_delete),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
                AppTextField(
                    value = importText,
                    onValueChange = { importText = it },
                    label = stringResource(R.string.codex_keys_batch),
                    placeholder = stringResource(R.string.codex_keys_import_hint),
                    singleLine = false,
                    minLines = 3,
                    maxLines = 6
                )
                AgentActionButton(
                    text = stringResource(R.string.codex_keys_import),
                    onClick = {
                        if (importText.isNotBlank()) {
                            onImportKeys(importText)
                            importText = ""
                        }
                    },
                    enabled = importText.isNotBlank()
                )
            }
            message?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Button(
                onClick = { onSave(name, baseUrl, model, apiKey) { onDismiss() } },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            ) {
                Text(stringResource(R.string.codex_provider_save_use))
            }
            if (provider != null) {
                TextButton(
                    onClick = onDeleteProvider,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.codex_provider_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}
