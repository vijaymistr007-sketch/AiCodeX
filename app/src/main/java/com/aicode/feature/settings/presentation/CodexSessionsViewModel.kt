package com.aicode.feature.settings.presentation

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.R
import com.aicode.feature.agent.domain.codex.CodexBackend
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 「Codex 会话」设置页的 ViewModel：列出 / 恢复 / 分叉 / 归档 / 删除线程。 */
@HiltViewModel
class CodexSessionsViewModel @Inject constructor(
    private val codexBackend: CodexBackend,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    private val _threads = MutableStateFlow<List<CodexBackend.CodexThread>>(emptyList())
    val threads: StateFlow<List<CodexBackend.CodexThread>> = _threads.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _loading.value = true
            _threads.value = codexBackend.listThreads()
            _loading.value = false
        }
    }

    fun resume(threadId: String) {
        viewModelScope.launch {
            _message.value = if (codexBackend.resumeThread(threadId)) {
                context.getString(R.string.codex_resume_success, threadId)
            } else {
                context.getString(R.string.codex_resume_failed)
            }
        }
    }

    fun fork(threadId: String) {
        viewModelScope.launch {
            val newId = codexBackend.forkThread(threadId)
            _message.value = if (newId != null) {
                context.getString(R.string.codex_fork_success, newId)
            } else {
                context.getString(R.string.codex_fork_failed)
            }
            refresh()
        }
    }

    fun archive(threadId: String) {
        viewModelScope.launch {
            _message.value = if (codexBackend.archiveThread(threadId)) {
                context.getString(R.string.codex_archive_success)
            } else {
                context.getString(R.string.codex_archive_failed)
            }
            refresh()
        }
    }

    fun delete(threadId: String) {
        viewModelScope.launch {
            _message.value = if (codexBackend.deleteThread(threadId)) {
                context.getString(R.string.codex_delete_success)
            } else {
                context.getString(R.string.codex_delete_failed)
            }
            refresh()
        }
    }

    fun clearMessage() {
        _message.value = null
    }
}
