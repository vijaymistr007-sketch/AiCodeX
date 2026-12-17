package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import com.aicode.core.theme.Radius
import com.aicode.feature.settings.presentation.codexModelId
import com.aicode.feature.settings.presentation.filterCodexModels
import androidx.compose.runtime.key
import com.aicode.feature.settings.presentation.validCodexUrl
import compose.icons.feathericons.Eye
import compose.icons.feathericons.EyeOff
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
            elapsedMs = viewModel.elapsedMs.collectAsStateWithLifecycle().value,
            message = message,
            onQuery = viewModel::queryModels,
            clearQuery = viewModel::clearQuery,
            onSave = { name, baseUrl, model, apiKey, seconds, onSaved ->
                viewModel.save(currentEditing?.id, name, baseUrl, model, apiKey, seconds, onSaved)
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
    elapsedMs: Long?,
    message: String?,
    onQuery: (String, String) -> Unit,
    clearQuery: () -> Unit,
    onSave: (String, String, String, String, Int?, () -> Unit) -> Unit,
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

    var timeout by remember(provider?.id) { mutableStateOf(provider?.streamIdleSeconds?.toString().orEmpty()) }
    val seconds = timeout.trim().toIntOrNull()
    val badTimeout = timeout.isNotBlank() && (seconds == null || seconds <= 0)
    var search by remember(provider?.id, models) { mutableStateOf("") }
    var modelTab by remember { mutableStateOf(false) }
    var attempted by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val changed = provider != null && baseUrl.trim().trimEnd('/') != provider.baseUrl
    val badName = name.isBlank() || name.trim().any { it.isISOControl() }
    val badUrl = !validCodexUrl(baseUrl)
    val badKey = ((provider == null || changed) && apiKey.isBlank()) || apiKey.trim().any { it.isISOControl() }
    val badModel = !codexModelId.matches(model.trim())
    val canQuery = !badUrl && !badKey && apiKey.isNotBlank()
    val configScroll = rememberScrollState()
    val modelScroll = rememberScrollState()

    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.semanticColors.cardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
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
            val focus = LocalFocusManager.current
            TabRow(selectedTabIndex = if (modelTab) 1 else 0, containerColor = MaterialTheme.semanticColors.cardSurface) {
                listOf(R.string.cxedit_config, R.string.cxedit_models).forEachIndexed { index, label ->
                    Tab(
                        selected = modelTab == (index == 1),
                        onClick = {
                            focus.clearFocus()
                            visible = false
                            modelTab = index == 1
                        },
                        text = { Text(stringResource(label)) }
                    )
                }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(if (modelTab) modelScroll else configScroll),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
            if (modelTab) {
            AppTextField(
                value = model,
                isError = attempted && badModel,
                onValueChange = { model = it },
                label = stringResource(R.string.codex_provider_model_id),
                placeholder = stringResource(R.string.codex_provider_model_hint)
            )
            if (attempted && badModel) CodexFieldError(R.string.cxedit_invalid_model)
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                AgentActionButton(
                    text = if (querying) stringResource(R.string.codex_provider_querying)
                    else stringResource(R.string.cxcheck_action),
                    onClick = { onQuery(baseUrl, apiKey) },
                    enabled = !querying && canQuery
                )
                Text(
                    stringResource(R.string.cxcheck_scope),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                if (!canQuery) {
                    Text(
                        text = stringResource(R.string.cxedit_query_hint),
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
            if (!querying && elapsedMs != null && canQuery) {
                Text(
                    stringResource(R.string.cxcheck_result, models.size, elapsedMs),
                    style = MaterialTheme.typography.labelLarge
                )
                val membership = when {
                    model.isBlank() -> R.string.cxcheck_unset
                    model.trim() in models -> R.string.cxcheck_listed
                    else -> R.string.cxcheck_missing
                }
                Text(stringResource(membership), style = MaterialTheme.typography.bodySmall)
            }
            if (models.isNotEmpty()) {
                val matches = remember(models, search) { filterCodexModels(models, search) }
                AppTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = stringResource(R.string.cxprovider_search),
                    placeholder = stringResource(R.string.cxprovider_search_hint)
                )
                if (matches.isEmpty()) {
                    Text(stringResource(R.string.cxprovider_no_match), style = MaterialTheme.typography.bodySmall)
                } else {
                Text(
                    text = stringResource(R.string.codex_provider_choose_model),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radius.mdLarge))
                        .padding(Spacing.sm)
                        .heightIn(max = 220.dp)
                        .verticalScroll(key(search) { rememberScrollState() })
                ) {
                    matches.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { focus.clearFocus(); model = item }
                                .padding(vertical = Spacing.md),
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
            }
            } else {
            Text(stringResource(R.string.cxedit_basic), style = MaterialTheme.typography.labelLarge)
            AppTextField(
                value = name,
                onValueChange = { name = it },
                isError = attempted && badName,
                label = stringResource(R.string.codex_provider_name),
                placeholder = stringResource(R.string.codex_provider_name_hint)
            )
            if (attempted && badName) CodexFieldError(R.string.cxedit_invalid_name)
            AppTextField(
                value = apiKey,
                onValueChange = { apiKey = it; clearQuery() },
                isError = attempted && badKey,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(if (visible) FeatherIcons.EyeOff else FeatherIcons.Eye,
                            stringResource(if (visible) R.string.cxedit_hide else R.string.cxedit_show))
                    }
                },
                label = stringResource(R.string.codex_provider_keys),
                placeholder = stringResource(
                    if (provider == null || changed) R.string.codex_provider_single_key
                    else R.string.codex_provider_keep_hint
                ),
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation()
            )
            if (attempted && badKey) CodexFieldError(R.string.cxedit_invalid_key)
            AppTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it; clearQuery() },
                isError = attempted && badUrl,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                label = stringResource(R.string.cxedit_url),
                placeholder = stringResource(R.string.codex_provider_url_hint)
            )
            if (attempted && badUrl) CodexFieldError(R.string.cxedit_invalid_url)
            Text("Codex CLI  ·  OpenAI Responses API", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            AppTextField(
                value = timeout,
                onValueChange = { timeout = it },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = stringResource(R.string.cxprovider_idle),
                placeholder = stringResource(R.string.cxprovider_default),
                isError = badTimeout
            )
            if (badTimeout) CodexFieldError(R.string.cxprovider_invalid)
            Text(stringResource(R.string.cxprovider_scope), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.semanticColors.subtleText)
            if (changed || provider == null) {
                Text(
                    text = stringResource(if (changed) R.string.cxedit_reset else R.string.cxedit_multi),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
            }
            if (provider != null && !changed) {
                SettingsDivider()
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
                            TextButton(enabled = provider.keys.size > 1, onClick = { onDeleteKey(key.id) }) {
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
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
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
            if (provider != null) {
                TextButton(onClick = onDeleteProvider, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.codex_provider_delete), color = MaterialTheme.colorScheme.error)
                }
            }
            }
            }
            message?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Button(
                onClick = {
                    focus.clearFocus()
                    visible = false
                    attempted = true
                    when {
                        badName || badUrl || badKey || badTimeout -> modelTab = false
                        badModel -> modelTab = true
                        else -> onSave(name, baseUrl, model, apiKey, seconds, onDismiss)
                    }
                },
                shape = RoundedCornerShape(Radius.mdLarge),
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            ) {
                Text(stringResource(R.string.codex_provider_save_use))
            }
        }
    }
}

@Composable
private fun CodexFieldError(label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
