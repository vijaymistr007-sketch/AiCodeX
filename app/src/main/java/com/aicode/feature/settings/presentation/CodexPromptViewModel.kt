package com.aicode.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.feature.agent.domain.codex.CodexPromptRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CodexPromptState(
    val original: String? = null,
    val text: String = "",
    val saving: Boolean = false,
    val saved: Boolean = false,
    val error: String? = null
) {
    val editable get() = original != null && !saving
    val canSave get() = editable && original != text
}

@HiltViewModel
class CodexPromptViewModel @Inject constructor(
    private val repository: CodexPromptRepository,
    @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context
) : ViewModel() {
    private val prefs = context.getSharedPreferences("codex_prompts", android.content.Context.MODE_PRIVATE)
    private val _basePrompt = MutableStateFlow(prefs.getString("baseInstructions", null))
    val basePrompt = _basePrompt.asStateFlow()

    fun saveBasePrompt(value: String?): Boolean {
        if (value != null && value.isBlank()) return false
        if (!prefs.edit().putString("baseInstructions", value).commit()) return false
        _basePrompt.value = value
        return true
    }

    private val _state = MutableStateFlow(CodexPromptState())
    val state = _state.asStateFlow()

    init { load() }

    fun retryLoad() {
        val current = state.value
        if (current.original == null && current.error != null) load()
    }

    private fun load() {
        _state.value = CodexPromptState()
        viewModelScope.launch {
            try {
                val text = repository.read()
                _state.value = CodexPromptState(original = text, text = text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = CodexPromptState(error = "无法读取全局指令。为保护原文件，已暂停编辑和保存。")
            }
        }
    }

    fun update(value: String) {
        val current = state.value
        if (!current.editable || current.text == value) return
        _state.value = current.copy(text = value, saved = false, error = null)
    }

    fun appendTemplate(template: String) {
        val text = state.value.text
        if (template !in text) update(if (text.isEmpty()) template else "$text\n\n$template")
    }

    fun save() {
        val draft = state.value
        if (!draft.canSave) return
        _state.value = draft.copy(saving = true, error = null)
        viewModelScope.launch {
            try {
                repository.save(draft.text)
                _state.value = draft.copy(original = draft.text, saved = true, error = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = draft.copy(error = "保存失败。草稿已保留，可继续编辑或重试。")
            }
        }
    }
}
