package com.aicode.feature.settings.presentation

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.R
import com.aicode.feature.agent.domain.codex.CodexBackend
import com.aicode.feature.agent.domain.codex.CodexCursors
import com.aicode.feature.agent.presentation.run.AgentRunManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CodexSessionsViewModel @Inject constructor(
    private val codexBackend: CodexBackend,
    private val runs: AgentRunManager,
    @param:ApplicationContext private val context: Context
) : ViewModel() {
    private val _threads = MutableStateFlow<List<CodexBackend.CodexThread>>(emptyList())
    val threads = _threads.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()
    private val _loadingMore = MutableStateFlow(false)
    val loadingMore = _loadingMore.asStateFlow()
    private val _hasMore = MutableStateFlow(false)
    val hasMore = _hasMore.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _archived = MutableStateFlow(false)
    val archived = _archived.asStateFlow()
    private val _acting = MutableStateFlow(false)
    val acting = _acting.asStateFlow()
    private val busy get() = _acting.value || _loading.value || _loadingMore.value
    private var pages = CodexCursors()

    init { refresh() }

    fun selectArchive(value: Boolean) {
        if (busy || value == _archived.value) return
        _archived.value = value
        _threads.value = emptyList()
        clearMessage()
        refresh()
    }

    fun refresh() { if (!busy) load(true) }
    fun loadMore() { if (!busy && _hasMore.value) load(false) }
    fun retry() { if (_hasMore.value) loadMore() else refresh() }

    private fun load(reset: Boolean) = viewModelScope.launch {
        if (reset) {
            pages = CodexCursors()
            _hasMore.value = false
        }
        val progress = if (reset) _loading else _loadingMore
        progress.value = true
        clearError()
        try {
            val page = codexBackend.listThreadsPage(pages.next, archived = _archived.value)
            _threads.value = if (reset) page.threads else (_threads.value + page.threads).distinctBy { it.id }
            if (!pages.advance(page.nextCursor)) _error.value = "分页游标重复或已达页数上限，请刷新"
            _hasMore.value = pages.next != null
        } catch (e: Exception) {
            ensureActive()
            _error.value = e.message ?: "Codex 会话加载失败"
        } finally {
            progress.value = false
        }
    }

    fun resume(threadId: String) = action {
        check(runs.bindSelectedThread(threadId, false) == threadId) { context.getString(R.string.codex_resume_failed) }
        context.getString(R.string.codex_resume_success, threadId)
    }

    fun fork(threadId: String) = action(reload = true) {
        context.getString(R.string.codex_fork_success, runs.bindSelectedThread(threadId, true))
    }

    fun archive(threadId: String) = action(remove = threadId) {
        check(codexBackend.archiveThread(threadId)) { context.getString(R.string.codex_archive_failed) }
        context.getString(R.string.codex_archive_success)
    }

    fun unarchive(threadId: String) = action(remove = threadId) {
        check(codexBackend.unarchiveThread(threadId)) { "取消归档失败" }
        "已移回当前会话"
    }

    fun delete(threadId: String) = action(remove = threadId) {
        check(codexBackend.deleteThread(threadId)) { context.getString(R.string.codex_delete_failed) }
        context.getString(R.string.codex_delete_success)
    }

    fun rename(threadId: String, name: String) = action {
        check(codexBackend.renameThread(threadId, name)) { "重命名失败" }
        _threads.value = _threads.value.map { if (it.id == threadId) it.copy(title = name.trim()) else it }
        context.getString(R.string.common_saved)
    }

    private fun action(remove: String? = null, reload: Boolean = false, block: suspend () -> String) = viewModelScope.launch {
        if (busy) return@launch
        _acting.value = true
        clearMessage()
        try {
            _message.value = block()
            if (remove != null) _threads.value = _threads.value.filterNot { it.id == remove }
        } catch (e: Exception) {
            ensureActive()
            _message.value = e.message ?: "会话操作失败"
            return@launch
        } finally {
            _acting.value = false
        }
        if (reload || remove != null) refresh()
    }

    fun clearMessage() { _message.value = null }
    fun clearError() { _error.value = null }
}
