package com.aicode.feature.settings.presentation

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.R
import com.aicode.feature.agent.domain.codex.CodexProvider
import com.aicode.feature.agent.domain.codex.CodexProviderQuery
import com.aicode.feature.agent.domain.codex.CodexProviderStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

    private val _models = MutableStateFlow<List<String>>(emptyList())
    val models: StateFlow<List<String>> = _models.asStateFlow()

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
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _busy.value = true
            runCatching { store.save(id, name, baseUrl, model, apiKey) }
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

    fun queryModels(baseUrl: String, apiKey: String) {
        if (baseUrl.isBlank()) {
            _queryError.value = context.getString(R.string.codex_provider_url_required)
            return
        }
        if (apiKey.isBlank()) {
            _queryError.value = context.getString(R.string.codex_provider_key_required)
            return
        }
        viewModelScope.launch {
            _querying.value = true
            _queryError.value = null
            _models.value = emptyList()
            runCatching { CodexProviderQuery.listModels(baseUrl, apiKey) }
                .onSuccess { list ->
                    _models.value = list
                    if (list.isEmpty()) {
                        _queryError.value = context.getString(R.string.codex_provider_no_models)
                    }
                }
                .onFailure {
                    _queryError.value = context.getString(R.string.codex_provider_query_failed, it.message ?: "")
                }
            _querying.value = false
        }
    }

    fun clearQuery() {
        _models.value = emptyList()
        _queryError.value = null
        _querying.value = false
    }

    fun clearMessage() {
        _message.value = null
    }
}
