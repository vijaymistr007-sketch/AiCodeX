package com.aicode.feature.settings.presentation

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.R
import com.aicode.feature.agent.domain.codex.CodexModelProfile
import com.aicode.feature.agent.domain.codex.CodexProvider
import com.aicode.feature.agent.domain.codex.CodexProviderQuery
import com.aicode.feature.agent.domain.codex.CodexProviderStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.net.URI
import javax.inject.Inject

/** 「自定义供应商」设置页的 ViewModel：管理 Codex 供应商、多把 API Key 与模型查询。 */
@HiltViewModel
class CodexProviderViewModel @Inject constructor(
    private val store: CodexProviderStore,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    val providers: StateFlow<List<CodexProvider>> = store.providers
    val activeId: StateFlow<String?> = store.activeId

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _models = MutableStateFlow<CodexCatalog?>(null)
    internal val models = _models.asStateFlow()

    private val _querying = MutableStateFlow(false)
    val querying: StateFlow<Boolean> = _querying.asStateFlow()

    private val _queryError = MutableStateFlow<String?>(null)
    val queryError: StateFlow<String?> = _queryError.asStateFlow()

    fun save(
        id: String?,
        name: String,
        baseUrl: String,
        model: String,
        apiKey: String,
        streamIdleSeconds: Int?,
        headers: Map<String, String>? = null,
        onSuccess: () -> Unit = {}
    ) = saveProvider(id, name, baseUrl, model, apiKey, streamIdleSeconds, headers, null, null, false, onSuccess)

    fun save(
        id: String?,
        name: String,
        baseUrl: String,
        model: String,
        apiKey: String,
        streamIdleSeconds: Int?,
        headers: Map<String, String>? = null,
        profiles: Map<String, CodexModelProfile>,
        modelIds: List<String>,
        officialClient: Boolean = false,
        onSaved: () -> Unit = {}
    ) = saveProvider(id, name, baseUrl, model, apiKey, streamIdleSeconds, headers, profiles, modelIds, officialClient, onSaved)

    private fun saveProvider(
        id: String?,
        name: String,
        baseUrl: String,
        model: String,
        apiKey: String,
        streamIdleSeconds: Int?,
        headers: Map<String, String>?,
        profiles: Map<String, CodexModelProfile>?,
        modelIds: List<String>?,
        officialClient: Boolean = false,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            _busy.value = true
            runCatching { store.save(id, name, baseUrl, model, apiKey, streamIdleSeconds, headers, profiles, modelIds, officialClient) }
                .onSuccess {
                    _message.value = context.getString(R.string.codex_provider_saved)
                    onSuccess()
                }
                .onFailure {
                    _message.value = context.getString(R.string.codex_provider_save_failed, it.message ?: "")
                }
            _busy.value = false
        }
    }

    fun select(id: String?) {
        viewModelScope.launch {
            runCatching { store.select(id) }
                .onFailure { _message.value = context.getString(R.string.codex_provider_switch_failed) }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            runCatching { store.delete(id) }
                .onSuccess { _message.value = context.getString(R.string.codex_provider_deleted) }
                .onFailure { _message.value = context.getString(R.string.codex_provider_delete_failed) }
        }
    }

    fun importKeys(providerId: String, text: String) {
        viewModelScope.launch {
            runCatching { store.importKeys(providerId, text) }
                .onSuccess { count ->
                    _message.value = if (count > 0) {
                        context.getString(R.string.codex_keys_imported, count)
                    } else {
                        context.getString(R.string.codex_keys_none_added)
                    }
                }
                .onFailure {
                    _message.value = context.getString(R.string.codex_keys_import_failed, it.message ?: "")
                }
        }
    }

    fun selectKey(providerId: String, keyId: String) {
        viewModelScope.launch {
            runCatching { store.selectKey(providerId, keyId) }
                .onFailure { _message.value = context.getString(R.string.codex_keys_switch_failed) }
        }
    }

    fun deleteKey(providerId: String, keyId: String) {
        viewModelScope.launch {
            runCatching { store.deleteKey(providerId, keyId) }
                .onFailure { _message.value = context.getString(R.string.codex_keys_delete_failed) }
        }
    }

    private val _elapsedMs = MutableStateFlow<Long?>(null)
    val elapsedMs = _elapsedMs.asStateFlow()
    private var queryJob: Job? = null

    private val _testing = MutableStateFlow(false)
    val testing = _testing.asStateFlow()
    private val _testResult = MutableStateFlow<String?>(null)
    val testResult = _testResult.asStateFlow()
    private var testJob: Job? = null

    suspend fun headerNames(id: String) = store.headerNames(id)

    fun testModel(baseUrl: String, apiKey: String, model: String, headers: Map<String, String>?, format: String, id: String?) {
        if (_testing.value || _querying.value) return
        _testing.value = true
        _testResult.value = null
        testJob = viewModelScope.launch {
            val result = runCatching {
                val (key, fields) = store.requestCredentials(id, baseUrl, apiKey, headers)
                CodexProviderQuery.testModel(baseUrl.trim().trimEnd('/'), key, model.trim(), fields, format)
            }
            coroutineContext.ensureActive()
            _testResult.value = result.fold(
                { context.getString(R.string.cx_probe_ok, model.trim(), it) },
                { error ->
                    val code = error.message?.let { Regex("HTTP [0-9]{3}").matchEntire(it)?.value }.orEmpty()
                    context.getString(R.string.cx_probe_error, code).trim()
                }
            )
            _testing.value = false
        }
    }

    fun queryModels(baseUrl: String, apiKey: String, id: String? = null, headers: Map<String, String>? = null) {
        if (_querying.value) return
        clearQuery()
        if (!validCodexUrl(baseUrl)) {
            _queryError.value = context.getString(R.string.cxedit_query_hint)
            return
        }
        if (id == null && apiKey.isBlank()) {
            _queryError.value = context.getString(R.string.codex_provider_key_required)
            return
        }
        _querying.value = true
        queryJob = viewModelScope.launch {
            val start = System.nanoTime()
            val result = runCatching {
                val (key, fields) = store.requestCredentials(id, baseUrl, apiKey, headers)
                CodexProviderQuery.modelCatalog(baseUrl.trim().trimEnd('/'), key, fields)
            }
            coroutineContext.ensureActive()
            val elapsed = (System.nanoTime() - start) / 1_000_000L
            result.onSuccess { list ->
                _models.value = CodexCatalog(id, baseUrl.trim().trimEnd('/'), list)
            }.onFailure {
                val status = (it as? com.aicode.feature.agent.domain.codex.CodexQueryRejected)
                    ?.message?.takeIf { text -> text.startsWith("HTTP ") }
                _queryError.value = context.getString(R.string.cxcheck_failure, elapsed) +
                    (status?.let { code -> " ($code)" } ?: "")
            }
            if (result.isSuccess) _elapsedMs.value = elapsed
            _querying.value = false
        }
    }

    fun clearQuery() {
        testJob?.cancel()
        testJob = null
        _testing.value = false
        _testResult.value = null
        queryJob?.cancel()
        queryJob = null
        _elapsedMs.value = null
        _models.value = null
        _queryError.value = null
        _querying.value = false
    }

    fun clearMessage() {
        _message.value = null
    }
}

internal data class CodexCatalog(
    val providerId: String?,
    val baseUrl: String,
    val entries: Map<String, CodexModelProfile?>
) {
    fun forProvider(id: String?, url: String) =
        entries.takeIf { providerId == id && baseUrl == url.trim().trimEnd('/') }.orEmpty()
}

internal fun codexDraft(id: String, saved: CodexModelProfile?, entries: Map<String, CodexModelProfile?>) =
    saved ?: entries[id.trim()] ?: CodexModelProfile(tools = false, reasoning = false)

internal val codexModelId = Regex("[A-Za-z0-9][A-Za-z0-9._:/+-]*")

internal fun filterCodexModels(models: List<String>, query: String): List<String> {
    val term = query.trim()
    return if (term.isEmpty()) models else models.filter { it.contains(term, ignoreCase = true) }
}

internal fun validCodexUrl(input: String): Boolean {
    val uri = runCatching { URI(input.trim()) }.getOrNull() ?: return false
    val host = uri.host?.lowercase() ?: return false
    if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
        uri.rawAuthority.endsWith(':') || (uri.port != -1 && uri.port !in 1..65535)
    ) return false
    val local = host in setOf("localhost", "[::1]", "[0:0:0:0:0:0:0:1]") ||
        (host.startsWith("127.") && host.split('.').let { parts ->
            parts.size == 4 && parts.all { it.toIntOrNull()?.toString() == it && it.toInt() in 0..255 }
        })
    return uri.scheme.equals("https", true) || (local && uri.scheme.equals("http", true))
}
