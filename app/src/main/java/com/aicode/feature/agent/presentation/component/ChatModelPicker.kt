package com.aicode.feature.agent.presentation.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aicode.R
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.AdaptiveModalBottomSheet
import com.aicode.core.ui.AppTextField
import com.aicode.feature.agent.domain.codex.CodexProvider
import com.aicode.feature.agent.domain.codex.availableModelIds
import com.aicode.feature.agent.domain.codex.CodexProviderQuery
import com.aicode.feature.agent.domain.codex.CodexProviderStore
import com.aicode.feature.settings.presentation.AgentEngineViewModel
import com.aicode.feature.settings.presentation.codexModelId
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// 请求由弹层作用域启动，VM 不保留会话选择、列表或测试结果。
@HiltViewModel
internal class ChatModelQueryViewModel @Inject constructor(
    private val store: CodexProviderStore,
) : ViewModel() {
    suspend fun fetch(provider: CodexProvider): List<String> {
        val (key, headers) = store.requestCredentials(provider.id, provider.baseUrl, "", null)
        return CodexProviderQuery.listModels(provider.baseUrl, key, headers).filter(codexModelId::matches)
    }

    suspend fun test(provider: CodexProvider, model: String): Long {
        val (key, headers) = store.requestCredentials(provider.id, provider.baseUrl, "", null)
        return CodexProviderQuery.testModel(provider.baseUrl, key, model, headers, "responses")
    }
}

private data class ModelTest(val provider: CodexProvider, val model: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatModelPicker(
    id: String?,
    model: String,
    onOpenSettings: () -> Unit = {},
    onSelect: (String?, String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val engine = hiltViewModel<AgentEngineViewModel>()
    val query = hiltViewModel<ChatModelQueryViewModel>()
    val providers by engine.providerList.collectAsStateWithLifecycle()
    val official = stringResource(R.string.cx_session_official)
    val defaultLabel = stringResource(R.string.cmp_default)
    val busy = stringResource(R.string.cmp_busy)
    val failed = stringResource(R.string.cmp_failed)
    val empty = stringResource(R.string.cmp_empty)
    val context = androidx.compose.ui.platform.LocalContext.current

    key(id, model, providers) {
        val scope = rememberCoroutineScope()
        val fetched = remember { mutableStateMapOf<String, List<String>>() }
        val notices = remember { mutableStateMapOf<String, String>() }
        val results = remember { mutableStateMapOf<ModelTest, String>() }
        val drafts = remember { mutableStateMapOf<String?, String>() }
        var pending by remember { mutableStateOf<ModelTest?>(null) }
        var search by remember { mutableStateOf("") }
        val term = search.trim()
        val expanded = remember(term) { mutableStateMapOf<String?, Boolean>() }

        fun fetch(provider: CodexProvider) {
            if (notices[provider.id] == busy) return
            notices[provider.id] = busy
            scope.launch {
                try {
                    val models = query.fetch(provider)
                    fetched[provider.id] = models
                    if (models.isEmpty()) notices[provider.id] = empty else notices.remove(provider.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notices[provider.id] = failed
                }
            }
        }

        AdaptiveModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = Spacing.lg)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.cmp_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = {
                        onDismiss()
                        onOpenSettings()
                    }) { Text(stringResource(R.string.cmp_settings)) }
                    TextButton(onClick = onReset) { Text(stringResource(R.string.cx_session_reset)) }
                }
                if (id != null && providers.none { it.id == id }) {
                    Text(stringResource(R.string.cx_session_missing), color = MaterialTheme.colorScheme.error)
                }
                AppTextField(search, { search = it }, placeholder = stringResource(R.string.cmp_search))
                LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(vertical = Spacing.md)) {
                    var found = false
                    (listOf<CodexProvider?>(null) + providers).forEach { provider ->
                        val pid = provider?.id
                        val name = provider?.name ?: official
                        val current = pid == id
                        val active = if (current) model.ifBlank { provider?.model.orEmpty() } else null
                        val all = buildList<String> {
                            if (active != null && active.isNotBlank()) add(active)
                            if (provider == null) add("") else {
                                add(provider.model)
                                addAll(provider.availableModelIds())
                                addAll(fetched[provider.id].orEmpty())
                            }
                        }.distinct()
                        val matches = name.contains(term, ignoreCase = true)
                        val visible = if (matches) all else all.filter {
                            it.ifBlank { defaultLabel }.contains(term, ignoreCase = true)
                        }
                        if (!matches && visible.isEmpty()) return@forEach
                        found = true
                        val open = expanded[pid] ?: (current || term.isNotEmpty())
                        item(key = "header:$pid") {
                            Row(Modifier.fillMaxWidth().clickable { expanded[pid] = !open }
                                .padding(vertical = Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                if (current) Text(stringResource(R.string.cmp_current), color = MaterialTheme.colorScheme.primary)
                                Text(if (open) "▴" else "▾", Modifier.padding(start = Spacing.sm))
                            }
                        }
                        if (!open) return@forEach
                        item(key = "input:$pid") {
                            val draft = drafts[pid].orEmpty()
                            val value = draft.trim()
                            val valid = codexModelId.matches(value)
                            val test = provider?.let { ModelTest(it, value) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AppTextField(draft, { drafts[pid] = it }, Modifier.weight(1f),
                                    placeholder = stringResource(R.string.cmp_manual))
                                TextButton(enabled = valid, onClick = { onSelect(pid, value) }) {
                                    Text(stringResource(R.string.cmp_use))
                                }
                                if (test != null) {
                                    TextButton(enabled = valid && results[test] != busy, onClick = { pending = test }) {
                                        Text(stringResource(R.string.cmp_test))
                                    }
                                }
                            }
                            if (provider != null) {
                                test?.let { results[it] }?.let { Text(it) }
                                TextButton(enabled = notices[provider.id] != busy, onClick = { fetch(provider) }) {
                                    Text(stringResource(R.string.cmp_fetch))
                                }
                                notices[provider.id]?.let { Text(it) }
                            }
                        }
                        items(visible, key = { "model:$pid:$it" }) { value ->
                            val test = provider?.let { ModelTest(it, value) }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { onSelect(pid, value) }.padding(vertical = Spacing.md)) {
                                    Text(value.ifBlank { defaultLabel })
                                    if (active == value) Text(stringResource(R.string.cmp_current), color = MaterialTheme.colorScheme.primary)
                                    test?.let { results[it] }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                }
                                if (test != null) {
                                    TextButton(enabled = results[test] != busy, onClick = { pending = test }) {
                                        Text(stringResource(R.string.cmp_test))
                                    }
                                }
                            }
                        }
                    }
                    if (!found) item { Text(stringResource(R.string.cmp_none)) }
                }
            }
        }
        pending?.let { test ->
            AlertDialog(
                onDismissRequest = { pending = null },
                text = { Text(stringResource(R.string.cmp_confirm, test.provider.name, test.model)) },
                dismissButton = {
                    TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cmp_cancel)) }
                },
                confirmButton = {
                    TextButton(onClick = {
                        pending = null
                        if (results[test] != busy) {
                            results[test] = busy
                            scope.launch {
                                results[test] = try {
                                    val latency = query.test(test.provider, test.model)
                                    context.getString(R.string.cmp_ok, latency)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    failed
                                }
                            }
                        }
                    }) { Text(stringResource(R.string.cmp_test)) }
                },
            )
        }
    }
}
