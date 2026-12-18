package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.agent.domain.codex.CodexPromptRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 「Codex 提示词」设置页的 ViewModel：读写 `~/.codex/AGENTS.md`。 */
@HiltViewModel
class CodexPromptViewModel @Inject constructor(
    private val repository: CodexPromptRepository
) : ViewModel() {

    private val _text = MutableStateFlow("")
    val text: StateFlow<String> = _text.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private val _saved = MutableStateFlow(false)
    val saved: StateFlow<Boolean> = _saved.asStateFlow()

    val failed = MutableStateFlow(false)
    val ready = MutableStateFlow(false)

    init { load() }

    fun load() {
        _loading.value = true
        viewModelScope.launch {
            runCatching { repository.read() }.onSuccess {
                _text.value = it
                ready.value = true
                failed.value = false
            }.onFailure { failed.value = true }
            _loading.value = false
        }
    }

    fun update(value: String) {
        _text.value = value
        _saved.value = false
    }

    fun save() {
        viewModelScope.launch {
            _saving.value = true
            _saved.value = runCatching { repository.save(_text.value) }.isSuccess
            failed.value = !_saved.value
            _saving.value = false
        }
    }
}
