package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import compose.icons.feathericons.ChevronDown
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import com.aicode.core.theme.Radius
import com.aicode.feature.settings.presentation.CodexCatalog
import com.aicode.feature.settings.presentation.codexModelId
import com.aicode.feature.settings.presentation.filterCodexModels
import androidx.compose.runtime.key
import com.aicode.feature.settings.presentation.validCodexUrl
import compose.icons.feathericons.Eye
import compose.icons.feathericons.EyeOff
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Link
import compose.icons.feathericons.PlayCircle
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
import com.aicode.core.ui.AppSwitch
import com.aicode.core.ui.AppTextField
import com.aicode.feature.agent.domain.codex.CodexModelProfile
import com.aicode.feature.agent.domain.codex.CodexProvider
import com.aicode.feature.agent.domain.codex.availableModelIds
import com.aicode.feature.agent.presentation.component.AgentActionButton
import com.aicode.feature.settings.presentation.CodexProviderViewModel
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Server
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.Trash2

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
            .padding(horizontal = Spacing.lg).padding(bottom = Spacing.xl)
    ) {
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
            SettingsDivider(insetForIcon = true)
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
                        subtitle = "${provider.model} · ${stringResource(R.string.cxprovider_counts,
                            provider.availableModelIds().size,
                            provider.keys.size)}\n${provider.baseUrl}",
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
        CodexProviderEditor(
            provider = currentEditing,
            busy = busy,
            catalog = models,
            querying = querying,
            queryError = queryError,
            elapsedMs = viewModel.elapsedMs.collectAsStateWithLifecycle().value,
            message = message,
            testing = viewModel.testing.collectAsStateWithLifecycle().value,
            testResult = viewModel.testResult.collectAsStateWithLifecycle().value,
            headerNames = viewModel::headerNames,
            onTest = viewModel::testModel,
            onQuery = viewModel::queryModels,
            clearQuery = viewModel::clearQuery,
            onSave = { name, baseUrl, model, apiKey, seconds, headers, profiles, modelIds, officialClient, onSaved ->
                viewModel.save(currentEditing?.id, name, baseUrl, model, apiKey, seconds, headers, profiles, modelIds, officialClient, onSaved)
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
                viewModel.clearQuery()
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
private fun CodexProviderEditor(
    provider: CodexProvider?,
    busy: Boolean,
    catalog: CodexCatalog?,
    querying: Boolean,
    queryError: String?,
    elapsedMs: Long?,
    message: String?,
    testing: Boolean,
    testResult: String?,
    headerNames: suspend (String) -> List<String>,
    onTest: (String, String, String, Map<String, String>?, String, String?) -> Unit,
    onQuery: (String, String, String?, Map<String, String>?) -> Unit,
    clearQuery: () -> Unit,
    onSave: (String, String, String, String, Int?, Map<String, String>?, Map<String, CodexModelProfile>, List<String>, Boolean, () -> Unit) -> Unit,
    onImportKeys: (String) -> Unit,
    onSelectKey: (String) -> Unit,
    onDeleteKey: (String) -> Unit,
    onDeleteProvider: () -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(provider?.id) { mutableStateOf(provider?.name.orEmpty()) }
    var baseUrl by remember(provider?.id) { mutableStateOf(provider?.baseUrl.orEmpty()) }
    var model by remember(provider?.id) { mutableStateOf(provider?.model.orEmpty()) }
    var profiles by remember(provider?.id) { mutableStateOf(provider?.profiles.orEmpty()) }
    val modelIds = remember(provider?.id) {
        mutableStateListOf<String>().apply {
            addAll(provider?.availableModelIds().orEmpty())
        }
    }
    var showModelEditor by remember(provider?.id) { mutableStateOf(false) }
    var editingModelId by remember(provider?.id) { mutableStateOf<String?>(null) }
    var newModelId by remember(provider?.id) { mutableStateOf("") }
    val duplicateManualModel = newModelId.trim().isNotEmpty() && newModelId.trim() in modelIds
    var modelSearch by remember(provider?.id) { mutableStateOf("") }
    var modelError by remember(provider?.id) { mutableStateOf(false) }
    var apiKey by remember(provider?.id) { mutableStateOf("") }
    var importText by remember(provider?.id) { mutableStateOf("") }

    var timeout by remember(provider?.id) { mutableStateOf(provider?.streamIdleSeconds?.toString().orEmpty()) }
    var officialClient by remember(provider?.id) { mutableStateOf(provider?.officialClient == true) }
    val seconds = timeout.trim().toIntOrNull()
    val badTimeout = timeout.isNotBlank() && (seconds == null || seconds <= 0)
    val entries = catalog?.forProvider(provider?.id, baseUrl).orEmpty()
    val models = remember(entries) { entries.keys.toList() }
    var search by remember(provider?.id, models) { mutableStateOf("") }
    var modelTab by remember { mutableStateOf(false) }
    var attempted by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val changed = provider != null && baseUrl.trim().trimEnd('/') != provider.baseUrl
    val badName = name.isBlank() || name.trim().any { it.isISOControl() }
    val badUrl = !validCodexUrl(baseUrl)
    val badKey = ((provider == null || changed) && apiKey.isBlank()) || apiKey.trim().any { it.isISOControl() }
    val badModel = !codexModelId.matches(model.trim())
    val id = provider?.id.takeUnless { changed }
    var savedNames by remember { mutableStateOf(emptyList<String>()) }
    var namesReady by remember { mutableStateOf(provider == null) }
    LaunchedEffect(provider?.id) {
        provider?.let { savedNames = headerNames(it.id) }
        namesReady = true
    }
    val rows = remember { mutableStateListOf<Pair<String, String>>() }
    var replacing by remember { mutableStateOf(false) }
    val headers = if (changed || replacing) rows.associate { it.first.trim() to it.second } else null
    val badHeaders = rows.any { (key, value) ->
        !headerToken.matches(key.trim()) || value.isBlank() || value.any { it !in ' '..'~' }
    } || rows.distinctBy { it.first.trim().lowercase() }.size != rows.size
    val canQuery = !badUrl && !badKey && !badHeaders &&
        (apiKey.isNotBlank() || (!changed && provider?.keys?.isNotEmpty() == true))
    var format by remember { mutableStateOf("responses") }
    var choosing by remember { mutableStateOf(false) }
    var testedModel by remember { mutableStateOf<String?>(null) }
    val formats = mapOf("responses" to "OpenAI Responses", "chat" to "OpenAI Chat Completions",
        "anthropic" to "Anthropic Messages", "gemini" to "Google Gemini")
    var headersOpen by remember { mutableStateOf(false) }
    val configScroll = rememberScrollState()
    val modelScroll = rememberScrollState()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false
    )) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            val focus = LocalFocusManager.current
            val accent = MaterialTheme.semanticColors.success
            val testModel: @Composable () -> Unit = {
                EditorHint(R.string.cxfull_fee)
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Radius.md),
                    enabled = canQuery && !badModel && !testing && !querying && !busy,
                    onClick = {
                        focus.clearFocus()
                        visible = false
                        testedModel = model.trim()
                        onTest(baseUrl, apiKey, model.trim(), headers, format, id)
                    }
                ) {
                    Icon(FeatherIcons.PlayCircle, null, Modifier.size(18.dp))
                    Text(stringResource(if (testing) R.string.cxfull_testing else R.string.cxfull_test),
                        Modifier.padding(start = Spacing.sm))
                }
                if (!testing && testedModel == model.trim()) {
                    testResult?.let { Text(it, Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    IconButton(onClick = onDismiss) {
                        Icon(FeatherIcons.ArrowLeft, stringResource(R.string.common_cancel))
                    }
                }
                Text(stringResource(if (provider == null) R.string.codex_provider_add_title
                    else R.string.codex_provider_edit_title), Modifier.weight(2f),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    TextButton(enabled = !busy && format == "responses", onClick = {
                        focus.clearFocus()
                        visible = false
                        attempted = true
                        when {
                            badName || badUrl || badKey || badTimeout || badHeaders -> {
                                modelTab = false
                                if (badHeaders) headersOpen = true
                            }
                            badModel -> modelTab = true
                            modelIds.isEmpty() -> modelTab = true
                            model.trim() !in modelIds -> modelTab = true
                            else -> onSave(name, baseUrl, model, apiKey, seconds, headers, profiles, modelIds.toList(), officialClient, onDismiss)
                        }
                    }) {
                        Text(stringResource(R.string.common_save),
                            color = if (!busy && format == "responses") accent else MaterialTheme.semanticColors.subtleText)
                    }
                }
            }
            Surface(shape = RoundedCornerShape(Radius.mdLarge), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.fillMaxWidth().selectableGroup().padding(Spacing.xs)) {
                    listOf(R.string.cxedit_config, R.string.cxedit_models).forEachIndexed { index, label ->
                        val selected = modelTab == (index == 1)
                        Surface(Modifier.weight(1f), shape = RoundedCornerShape(Radius.md),
                            color = if (selected) MaterialTheme.semanticColors.cardSurface
                                else MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Text(stringResource(label), Modifier.selectable(selected, role = Role.Tab) {
                                focus.clearFocus()
                                visible = false
                                modelTab = index == 1
                            }.padding(Spacing.sm), textAlign = TextAlign.Center,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.semanticColors.subtleText,
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            if (choosing) {
                AdaptiveModalBottomSheet(onDismissRequest = { choosing = false },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    alwaysBottom = true,
                    containerColor = MaterialTheme.semanticColors.cardSurface) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.lg)) {
                        Text(stringResource(R.string.cxfull_format), style = MaterialTheme.typography.titleMedium)
                        EditorHint(R.string.cxfull_cli)
                        formats.forEach { (code, title) ->
                            Row(Modifier.fillMaxWidth().clickable {
                                if (format != code) {
                                    format = code
                                    testedModel = null
                                }
                                choosing = false
                            }.padding(vertical = Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
                                Text(title, Modifier.weight(1f))
                                if (format == code) Icon(FeatherIcons.Check, null)
                            }
                        }
                    }
                }
            }
            Column(
                Modifier.weight(1f).verticalScroll(if (modelTab) modelScroll else configScroll),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
            if (modelTab) {
            EditorGroup(R.string.cxedit_models) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.cxmodel_added, modelIds.size),
                        Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (models.isNotEmpty()) {
                        TextButton(onClick = {
                            val additions = models.filterNot { it in modelIds }
                            modelIds.addAll(additions)
                            profiles = profiles + additions.mapNotNull { modelId ->
                                entries[modelId]?.let { modelId to it }
                            }
                            if (model.isBlank()) model = modelIds.firstOrNull().orEmpty()
                        }) { Text(stringResource(R.string.cxmodel_add_all)) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    AppTextField(
                        value = newModelId,
                        onValueChange = { newModelId = it },
                        modifier = Modifier.weight(1f),
                        label = stringResource(R.string.cxmodel_add_manual),
                        placeholder = stringResource(R.string.codex_provider_model_hint),
                        isError = newModelId.isNotBlank() && (!codexModelId.matches(newModelId.trim()) || duplicateManualModel)
                    )
                    TextButton(enabled = codexModelId.matches(newModelId.trim()) && !duplicateManualModel,
                        onClick = {
                            val next = newModelId.trim()
                            modelIds.add(next)
                            if (model.isBlank()) model = next
                            newModelId = ""
                        }) { Text(stringResource(R.string.cxmodel_add)) }
                }
                if (duplicateManualModel) Text(stringResource(R.string.cxmodel_duplicate),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                AppTextField(
                    value = modelSearch,
                    onValueChange = { modelSearch = it },
                    placeholder = stringResource(R.string.cxmodel_search),
                    leadingIcon = { Icon(FeatherIcons.Server, null, Modifier.size(18.dp)) }
                )
                val managed = modelIds.filter { filterCodexModels(listOf(it), modelSearch).isNotEmpty() }
                if (managed.isEmpty()) {
                    Text(stringResource(if (modelIds.isEmpty()) R.string.cxmodel_empty else R.string.cxprovider_no_match),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.semanticColors.subtleText)
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                    ) {
                        items(managed, key = { it }) { modelId ->
                            ManagedModelCard(
                                modelId = modelId,
                                isDefault = modelId == model,
                                profile = profiles[modelId] ?: entries[modelId],
                                canRemove = modelIds.size > 1,
                                canTest = canQuery && format == "responses" && !busy && !querying,
                                testing = testing,
                                testResult = testResult.takeIf { testedModel == modelId },
                                onTest = {
                                    testedModel = modelId
                                    onTest(baseUrl, apiKey, modelId, headers, format, id)
                                },
                                onSetDefault = { model = modelId },
                                onEdit = { editingModelId = modelId; showModelEditor = true },
                                onRemove = {
                                    modelIds.remove(modelId)
                                    profiles = profiles - modelId
                                    if (model == modelId) model = modelIds.firstOrNull().orEmpty()
                                }
                            )
                        }
                    }
                }
                if (modelError) Text(stringResource(R.string.cxmodel_duplicate), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                if (attempted && (modelIds.isEmpty() || model !in modelIds)) CodexFieldError(R.string.cxedit_invalid_model)
                if (showModelEditor) {
                    val target = editingModelId ?: newModelId.trim().takeIf { it in modelIds } ?: model
                    CodexModelEditor(
                        model = target,
                        saved = profiles,
                        entries = entries,
                        existingModelIds = modelIds.toSet(),
                        onDismiss = { showModelEditor = false; editingModelId = null },
                        onApply = { modelId, profile ->
                            val oldId = editingModelId
                            if (oldId != null && oldId != modelId && modelId in modelIds) {
                                modelError = true
                            } else {
                                if (oldId != null && oldId != modelId) {
                                    val index = modelIds.indexOf(oldId)
                                    if (index >= 0) modelIds[index] = modelId
                                    profiles = profiles - oldId
                                    if (model == oldId) model = modelId
                                } else if (modelId !in modelIds) {
                                    modelIds.add(modelId)
                                }
                                profiles = profiles + (modelId to profile)
                                editingModelId = null
                                modelError = false
                                showModelEditor = false
                            }
                        }
                    )
                }
            }
            EditorGroup(R.string.cxfull_list) {
                AgentActionButton(
                    text = if (querying) stringResource(R.string.codex_provider_querying)
                    else stringResource(R.string.cxfull_fetch),
                    onClick = { focus.clearFocus(); onQuery(baseUrl, apiKey, id, headers) },
                    enabled = !querying && !testing && canQuery && !busy
                )
                Text(stringResource(R.string.cxcheck_scope),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.semanticColors.subtleText)
                if (!canQuery) Text(stringResource(R.string.cxfull_hint),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.semanticColors.subtleText)
                if (querying) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                queryError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (!querying && elapsedMs != null && canQuery) {
                    Text(stringResource(R.string.cxcheck_result, models.size, elapsedMs), style = MaterialTheme.typography.labelLarge)
                }
                val available = models.filterNot { it in modelIds }
                if (available.isNotEmpty()) {
                    AppTextField(value = search, onValueChange = { search = it },
                        label = stringResource(R.string.cxprovider_search), placeholder = stringResource(R.string.cxprovider_search_hint))
                    val matches = remember(available, search) { filterCodexModels(available, search) }
                    if (matches.isEmpty()) Text(stringResource(R.string.cxprovider_no_match), style = MaterialTheme.typography.bodySmall)
                    else LazyColumn(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.lg))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .heightIn(max = 280.dp).padding(Spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                    ) {
                        items(matches, key = { it }) { item ->
                            val profile = entries[item]
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.mdLarge))
                                .clickable {
                                    modelIds.add(item)
                                    if (model.isBlank()) model = item
                                    profile?.let { profiles = profiles + (item to it) }
                                }.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(item, style = MaterialTheme.typography.bodyMedium)
                                    profile?.contextWindow?.let { Text(stringResource(R.string.cxmodel_context, "${(it + 999) / 1000}K"),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.semanticColors.subtleText) }
                                }
                                Icon(FeatherIcons.Plus, stringResource(R.string.cxmodel_add), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
            } else {
            ProviderLabel(R.string.codex_provider_name)
            AppTextField(
                value = name,
                onValueChange = { name = it },
                isError = attempted && badName,
                trailingIcon = { if (!badName) Icon(FeatherIcons.Check, null, tint = accent) },
                placeholder = stringResource(R.string.codex_provider_name_hint)
            )
            if (attempted && badName) CodexFieldError(R.string.cxedit_invalid_name)
            ProviderLabel(R.string.codex_provider_keys)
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
                placeholder = stringResource(
                    if (provider == null || changed) R.string.codex_provider_single_key
                    else R.string.codex_provider_keep_hint
                ),
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation()
            )
            if (attempted && badKey) CodexFieldError(R.string.cxedit_invalid_key)
            ProviderLabel(R.string.cxedit_url)
            AppTextField(
                value = baseUrl,
                onValueChange = {
                    if (baseUrl.trim().trimEnd('/') != it.trim().trimEnd('/')) {
                        rows.clear()
                        replacing = provider != null
                    }
                    baseUrl = it
                    clearQuery()
                },
                isError = attempted && badUrl,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                trailingIcon = { Icon(FeatherIcons.Link, null, Modifier.size(18.dp)) },
                placeholder = stringResource(R.string.codex_provider_url_hint)
            )
            if (attempted && badUrl) CodexFieldError(R.string.cxedit_invalid_url)
            if (changed || provider == null) {
                Text(
                    text = stringResource(if (changed) R.string.cxedit_reset else R.string.cxedit_multi),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
            }
            ProviderLabel(R.string.cxfull_headers)
            val headerSummary = if (changed || replacing) rows.map { it.first } else savedNames
            ProviderChoice(headerSummary.joinToString { "$it: ••••••" }.ifBlank {
                stringResource(R.string.cxfull_add)
            }, headersOpen) {
                focus.clearFocus()
                visible = false
                headersOpen = !headersOpen
            }
            if (headersOpen) {
                EditorHint(R.string.cxfull_replace)
                if (!changed && !replacing) {
                    savedNames.forEachIndexed { index, key ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("$key  ••••••", Modifier.weight(1f))
                            TextButton(onClick = {
                                replacing = true
                                savedNames.forEachIndexed { i, name -> if (i != index) rows.add(name to "") }
                                clearQuery()
                            }) { Text(stringResource(R.string.common_delete)) }
                        }
                    }
                }
                rows.forEachIndexed { index, (key, value) ->
                    SettingsDivider()
                    AppTextField(value = key, label = stringResource(R.string.cxfull_key),
                        onValueChange = { rows[index] = it to value; clearQuery() })
                    AppTextField(value = value, label = stringResource(R.string.cxfull_value),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                        onValueChange = { rows[index] = key to it; clearQuery() })
                    TextButton(onClick = { rows.removeAt(index); clearQuery() }) {
                        Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
                if (badHeaders) CodexFieldError(R.string.cxfull_invalid)
                TextButton(enabled = namesReady || changed, onClick = {
                    if (!replacing && !changed) savedNames.forEach { rows.add(it to "") }
                    replacing = true
                    rows.add("" to "")
                    clearQuery()
                }) { Text(stringResource(R.string.cxfull_add)) }
                if (replacing && !changed && provider != null) {
                    TextButton(onClick = { replacing = false; rows.clear(); clearQuery() }) {
                        Text(stringResource(R.string.cxfull_restore))
                    }
                }
            }
            if (!headersOpen && badHeaders) CodexFieldError(R.string.cxfull_invalid)
            ProviderLabel(R.string.cxfull_format)
            ProviderChoice(formats.getValue(format), true) {
                focus.clearFocus()
                visible = false
                choosing = true
            }
            ProviderLabel(R.string.cxprovider_idle)
            AppTextField(
                value = timeout,
                onValueChange = { timeout = it },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                placeholder = stringResource(R.string.cxprovider_default),
                isError = badTimeout
            )
            if (badTimeout) CodexFieldError(R.string.cxprovider_invalid)
            EditorHint(R.string.cxprovider_scope)
            Row(
                Modifier.fillMaxWidth().toggleable(officialClient, enabled = !busy, role = Role.Switch) {
                    officialClient = it
                }.padding(vertical = Spacing.sm),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(stringResource(R.string.cxprovider_official_client), style = MaterialTheme.typography.labelLarge)
                    Text(stringResource(R.string.cxprovider_official_client_hint),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.semanticColors.subtleText)
                }
                AppSwitch(officialClient, onCheckedChange = null, enabled = !busy)
            }
            testModel()
            if (provider != null && !changed) {
                SettingsGroup {
                Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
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
                                TextButton(onClick = { clearQuery(); onSelectKey(key.id) }) {
                                    Text(stringResource(R.string.codex_keys_switch))
                                }
                            }
                            TextButton(enabled = provider.keys.size > 1, onClick = { clearQuery(); onDeleteKey(key.id) }) {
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
                            clearQuery()
                            onImportKeys(importText)
                            importText = ""
                        }
                    },
                    enabled = importText.isNotBlank()
                )
                }
                }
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
            if (format != "responses") CodexFieldError(R.string.cxfull_diagnostic)
        }
        }
    }
}

@Composable
private fun ManagedModelCard(
    modelId: String,
    isDefault: Boolean,
    profile: CodexModelProfile?,
    canRemove: Boolean,
    canTest: Boolean,
    testing: Boolean,
    testResult: String?,
    onTest: () -> Unit,
    onSetDefault: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(Radius.lg),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(modelId, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (isDefault) ModelBadge(stringResource(R.string.cxmodel_default), selected = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                if (profile?.contextWindow != null) {
                    ModelBadge(stringResource(R.string.cxmodel_context, "${(profile.contextWindow + 999) / 1000}K"))
                } else ModelBadge(stringResource(R.string.cxmodel_unknown))
                if (profile?.imageInput == true) ModelBadge(stringResource(R.string.cxmodel_image))
                if (profile?.tools == true) ModelBadge(stringResource(R.string.cxmodel_tools))
                if (profile?.reasoning == true) ModelBadge(stringResource(R.string.cxmodel_reasoning))
            }
            testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                TextButton(onClick = onTest, enabled = canTest && !testing, contentPadding = PaddingValues(horizontal = Spacing.sm)) {
                    Text(stringResource(if (testing) R.string.cxfull_testing else R.string.cxmodel_test))
                }
                if (!isDefault) TextButton(onClick = onSetDefault, contentPadding = PaddingValues(horizontal = Spacing.sm)) {
                    Text(stringResource(R.string.cxmodel_make_default))
                }
                TextButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = Spacing.sm)) {
                    Text(stringResource(R.string.cxmodel_edit))
                }
                androidx.compose.material3.IconButton(onClick = onRemove, enabled = canRemove) {
                    Icon(FeatherIcons.Trash2, stringResource(R.string.cxmodel_delete),
                        tint = if (canRemove) MaterialTheme.colorScheme.error else MaterialTheme.semanticColors.subtleText)
                }
            }
        }
    }
}

@Composable
private fun ModelBadge(text: String, selected: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(Radius.pill),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.semanticColors.capsuleSurface
    ) {
        Text(text, Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1)
    }
}

private val headerToken = Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]+")

@Composable
private fun ProviderLabel(label: Int) {
    Text(stringResource(label), Modifier.padding(top = Spacing.sm),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ProviderChoice(value: String, down: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(Radius.mdLarge),
        color = MaterialTheme.semanticColors.cardSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.md),
            verticalAlignment = Alignment.CenterVertically) {
            Text(value, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(if (down) FeatherIcons.ChevronDown else FeatherIcons.ChevronRight, null,
                Modifier.size(18.dp), tint = MaterialTheme.semanticColors.subtleText)
        }
    }
}

@Composable
private fun EditorGroup(title: Int, content: @Composable ColumnScope.() -> Unit) {
    SettingsGroup {
        Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun EditorHint(label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.semanticColors.subtleText)
}

@Composable
private fun CodexFieldError(label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
