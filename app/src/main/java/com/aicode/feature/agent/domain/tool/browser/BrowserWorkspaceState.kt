package com.aicode.feature.agent.domain.tool.browser

import com.aicode.feature.workspace.domain.model.WorkspaceRef
import javax.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import java.util.UUID
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.withLock

class BrowserWorkspaceToken internal constructor(internal val workspaceRef: WorkspaceRef? = null)

internal class BrowserForeground(val sessionId: String, val token: BrowserWorkspaceToken, val tabId: String)
internal class BrowserChatPreview(val target: BrowserForeground, val url: String, val action: String)
internal class BrowserHandoff(val target: BrowserForeground) {
    val id = UUID.randomUUID().toString()
    val completed = CompletableDeferred<Boolean>()
}

internal class StaleBrowserWorkspaceException : CancellationException("Browser workspace changed")

@Singleton
class BrowserWorkspaceState @Inject constructor() {
    internal val lock = Any()
    internal val modelCalls = kotlinx.coroutines.sync.Mutex()
    private val _token = MutableStateFlow<BrowserWorkspaceToken?>(BrowserWorkspaceToken())
    internal val token = _token.asStateFlow()
    private val _backendChanges = MutableStateFlow(0L)
    internal val backendChanges = _backendChanges.asStateFlow()
    private val _handoff = MutableStateFlow<BrowserHandoff?>(null)
    internal val handoff = _handoff.asStateFlow()
    private val _chatPreview = MutableStateFlow<BrowserChatPreview?>(null)
    internal val chatPreview = _chatPreview.asStateFlow()

    internal fun showChatPreview(preview: BrowserChatPreview) = synchronized(lock) {
        if (isCurrent(preview.target.token) && _handoff.value == null) _chatPreview.value = preview
    }

    internal fun clearChatPreview(sessionId: String? = null) = synchronized(lock) {
        if (sessionId == null || _chatPreview.value?.target?.sessionId == sessionId) _chatPreview.value = null
    }

    internal suspend fun withManualPreview(token: BrowserWorkspaceToken, block: suspend () -> Unit) {
        modelCalls.withLock {
            withOperation(token) {
                if (_handoff.value == null) block()
            }
        }
    }

    internal fun beginHandoff(target: BrowserForeground): BrowserHandoff = synchronized(lock) {
        requireCurrent(target.token)
        check(_handoff.value == null)
        clearChatPreview()
        BrowserHandoff(target).also { _handoff.value = it }
    }

    internal fun completeHandoff(id: String, success: Boolean) = synchronized(lock) {
        val current = _handoff.value?.takeIf { it.id == id } ?: return@synchronized
        _handoff.value = null
        current.completed.complete(success)
        Unit
    }

    internal fun matchesTarget(target: BrowserForeground, sessionId: String?, ref: WorkspaceRef?, tabId: String): Boolean =
        isCurrent(target.token) && ref != null && ref == target.token.workspaceRef &&
            sessionId == target.sessionId && tabId == target.tabId

    internal var backendGeneration = 0L
        private set
    private val operations = mutableSetOf<Job>()
    private var cleanupPending = false
    private var clearTabs: (suspend () -> Unit)? = null

    internal fun changeBackend(publish: () -> Unit) = synchronized(lock) {
        invalidate()
        backendGeneration++
        publish()
        _backendChanges.value = backendGeneration
    }

    internal fun invalidate() = synchronized(lock) {
        clearChatPreview()
        if (_token.value != null) {
            cleanupPending = true
            _token.value = null
        }
        _handoff.value?.completed?.cancel(StaleBrowserWorkspaceException())
        _handoff.value = null
    }

    internal fun activate(ref: WorkspaceRef?) = synchronized(lock) {
        check(!cleanupPending)
        if (_token.value == null) _token.value = BrowserWorkspaceToken(ref)
    }

    internal fun registerTabCleanup(clear: suspend () -> Unit) = synchronized(lock) {
        clearTabs = clear
    }

    internal suspend fun drainAndClear() {
        val jobs = synchronized(lock) {
            if (!cleanupPending) return
            operations.toList()
        }
        jobs.forEach { it.cancel(StaleBrowserWorkspaceException()) }
        jobs.joinAll()
        synchronized(lock) { clearTabs }?.invoke()
        synchronized(lock) { cleanupPending = false }
    }

    internal fun requireCurrent(expected: BrowserWorkspaceToken?) {
        if (!isCurrent(expected)) throw StaleBrowserWorkspaceException()
    }

    internal fun isCurrent(expected: BrowserWorkspaceToken?): Boolean =
        expected != null && token.value === expected

    internal suspend fun <T> withOperation(expected: BrowserWorkspaceToken?, block: suspend () -> T): T = coroutineScope {
        val job = coroutineContext.job
        synchronized(lock) {
            requireCurrent(expected)
            operations.add(job)
        }
        // Keep the operation registered until its structured children and cancellation cleanup finish.
        job.invokeOnCompletion { synchronized(lock) { operations.remove(job) } }
        block().also { requireCurrent(expected) }
    }
}
