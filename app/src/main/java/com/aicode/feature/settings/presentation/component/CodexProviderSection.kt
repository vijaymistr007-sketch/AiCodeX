package com.aicode.feature.settings.presentation.component

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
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
import com.aicode.core.ui.AppTextField
import com.aicode.feature.agent.domain.codex.CodexModelProfile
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
            onSave = { name, baseUrl, model, apiKey, seconds, headers, profiles, onSaved ->
                viewModel.save(currentEditing?.id, name, baseUrl, model, apiKey, seconds, headers, profiles, onSaved)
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
    onSave: (String, String, String, String, Int?, Map<String, String>?, Map<String, CodexModelProfile>, () -> Unit) -> Unit,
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
    var showModelEditor by remember(provider?.id) { mutableStateOf(false) }
    var apiKey by remember(provider?.id) { mutableStateOf("") }
    var importText by remember(provider?.id) { mutableStateOf("") }

    var timeout by remember(provider?.id) { mutableStateOf(provider?.streamIdleSeconds?.toString().orEmpty()) }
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
                            else -> onSave(name, baseUrl, model, apiKey, seconds, headers, profiles, onDismiss)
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
            AppTextField(
                value = model,
                isError = attempted && badModel,
                onValueChange = { model = it },
                label = stringResource(R.string.codex_provider_model_id),
                placeholder = stringResource(R.string.codex_provider_model_hint)
            )
            if (attempted && badModel) CodexFieldError(R.string.cxedit_invalid_model)
            TextButton(onClick = { focus.clearFocus(); showModelEditor = true }) {
                Text(stringResource(R.string.provider_edit_model))
            }
            if (showModelEditor) {
                CodexModelEditor(
                    model = model.trim(),
                    saved = profiles,
                    entries = entries,
                    onDismiss = { showModelEditor = false },
                    onApply = { modelId, profile ->
                        model = modelId
                        profiles = profiles + (modelId to profile)
                        showModelEditor = false
                    }
                )
            }
            Text(formats.getValue(format), style = MaterialTheme.typography.labelLarge)
            testModel()
            }
            EditorGroup(R.string.cxfull_list) {
                AgentActionButton(
                    text = if (querying) stringResource(R.string.codex_provider_querying)
                    else stringResource(R.string.cxfull_fetch),
                    onClick = { focus.clearFocus(); onQuery(baseUrl, apiKey, id, headers) },
                    enabled = !querying && !testing && canQuery && !busy
                )
                Text(
                    stringResource(R.string.cxcheck_scope),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.semanticColors.subtleText
                )
                if (!canQuery) {
                    Text(
                        text = stringResource(R.string.cxfull_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.semanticColors.subtleText
                    )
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
