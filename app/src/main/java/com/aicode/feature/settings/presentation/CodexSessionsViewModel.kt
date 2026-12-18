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
import kotlinx.serialization.json.*
import javax.inject.Inject

@HiltViewModel
class CodexSessionsViewModel @Inject constructor(
    private val codexBackend: CodexBackend,
    private val runs: AgentRunManager,
    @param:ApplicationContext private val context: Context
) : ViewModel() {
    internal suspend fun historyPage(threadId: String, cursor: String?): Pair<Map<String, String>, String?> {
        val page = codexBackend.extensionRequest("thread/turns/list", buildJsonObject {
            put("threadId", threadId)
            put("limit", 10)
            put("itemsView", "full")
            cursor?.let { put("cursor", it) }
        })
        val turns = page.getValue("data").jsonArray.associate { value ->
            val turn = value.jsonObject
            val messages = turn.getValue("items").jsonArray.mapNotNull { item ->
                val obj = item.jsonObject
                when (obj["type"]?.jsonPrimitive?.content) {
                    "userMessage" -> "你\n" + obj.getValue("content").jsonArray.joinToString("\n") {
                        it.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: "[附件]"
                    }
                    "agentMessage" -> "Codex\n" + obj.getValue("text").jsonPrimitive.content
                    "commandExecution" -> "终端\n" + listOfNotNull(
                        obj["command"]?.jsonPrimitive?.contentOrNull,
                        obj["aggregatedOutput"]?.jsonPrimitive?.contentOrNull
                    ).joinToString("\n").ifBlank { obj.toString() }
                    "fileChange" -> "文件修改\n" + obj["changes"]?.toString().orEmpty().ifBlank { obj.toString() }
                    "reasoning", "reasoningSummary" -> "推理\n" + obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { obj.toString() }
                    "collabAgentToolCall" -> "子代理\n" + obj.toString()
                    else -> if (obj["type"]?.jsonPrimitive?.contentOrNull?.contains("mcp", ignoreCase = true) == true) {
                        "MCP\n" + obj.toString()
                    } else null
                }
            }
            val error = (turn["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
            turn.getValue("id").jsonPrimitive.content to (messages + listOfNotNull(error))
                .joinToString("\n\n").ifBlank { "本回合没有文本消息" }
        }
        return turns to page["nextCursor"]?.jsonPrimitive?.contentOrNull
    }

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
    private var retryAppend = false

    internal val terminalTarget = codexBackend.compactTarget
    private val _terminals = MutableStateFlow(TerminalPage())
    internal val terminals = _terminals.asStateFlow()

    internal fun refreshTerminals(stop: SessionTerminal? = null) {
        val target = terminalTarget.value ?: return
        val previous = _terminals.value
        if (previous.loading || busy) return
        if (stop != null && (previous.target != target || previous.rows.none { it === stop })) return
        _terminals.value = TerminalPage(target, loading = true)
        viewModelScope.launch {
            try {
                if (terminalTarget.value != target) return@launch
                val sent = stop == null || codexBackend.terminateBackgroundTerminal(target, stop.processId)
                ensureActive()
                if (terminalTarget.value != target) return@launch
                val response = codexBackend.backgroundTerminals(target)
                ensureActive()
                if (terminalTarget.value != target) return@launch
                val page = response?.toTerminalPage(target)
                _terminals.value = when {
                    page == null -> TerminalPage(target, notice = if (stop == null) "读取失败，请检查连接和 Codex 版本" else "无法确认终止结果，请刷新")
                    !sent -> page.copy(notice = "终止请求失败，请检查列表")
                    stop == null -> page
                    page.rows.any { it.processId == stop.processId } -> page.copy(notice = "该终端仍在列表中，请稍后刷新")
                    page.more -> page.copy(notice = "首页未找到该终端，无法确认退出")
                    else -> page.copy(notice = "该终端已不在列表中")
                }
            } finally {
                if (_terminals.value.loading) _terminals.value = TerminalPage()
            }
        }
    }

    init { refresh() }

    fun selectArchive(value: Boolean) {
        if (busy || value == _archived.value) return
        _archived.value = value
        _threads.value = emptyList()
        pages = CodexCursors()
        _hasMore.value = false
        clearMessage()
        refresh()
    }

    fun refresh() { if (!busy) load(true) }
    fun loadMore() { if (!busy && _hasMore.value) load(false) }
    fun retry() { if (retryAppend) loadMore() else refresh() }

    private fun load(reset: Boolean) = viewModelScope.launch {
        val requestedPages = if (reset) CodexCursors() else pages
        retryAppend = false
        val progress = if (reset) _loading else _loadingMore
        progress.value = true
        clearError()
        try {
            val page = codexBackend.listThreadsPage(requestedPages.next, archived = _archived.value)
            pages = requestedPages
            _threads.value = if (reset) page.threads else (_threads.value + page.threads).distinctBy { it.id }
            if (!pages.advance(page.nextCursor)) _error.value = "分页游标重复或已达页数上限，请刷新"
            _hasMore.value = pages.next != null
        } catch (e: Exception) {
            ensureActive()
            retryAppend = !reset
            _error.value = e.message?.takeIf { it.isNotBlank() } ?: "Codex 会话加载失败"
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
